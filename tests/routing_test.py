from pathlib import Path
import socketserver,http.server,threading,socket,struct,subprocess,json,urllib.request,urllib.parse
import os, re, selectors, sys, time

class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address=True
    daemon_threads=True
class Phone(socketserver.BaseRequestHandler):
    def exact(self,count):
        value=b''
        while len(value)<count:
            chunk=self.request.recv(count-len(value))
            if not chunk:raise EOFError()
            value+=chunk
        return value
    def handle(self):
        self.request.settimeout(4)
        try:
            start=self.exact(2);self.exact(start[1]);self.request.sendall(b'\x05\x00')
            request=self.exact(4)
            if request[3]==1:self.exact(4)
            elif request[3]==3:self.exact(self.exact(1)[0])
            elif request[3]==4:self.exact(16)
            self.exact(2)
            self.request.sendall(b'\x05\x00\x00\x01\x7f\x00\x00\x01\x00\x50')
            data=b''
            while b'\r\n\r\n' not in data:data+=self.request.recv(4096)
            self.request.sendall(b'HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nPHONE')
        except (OSError,EOFError):pass
class Direct(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(200);self.send_header('Content-Length','6');self.end_headers();self.wfile.write(b'DIRECT')
    def log_message(self,*args):pass
class Dns(socketserver.BaseRequestHandler):
    def handle(self):
        data,sock=self.request;end=12
        while data[end]:end+=1+data[end]
        end+=5
        qtype=struct.unpack('!H',data[end-4:end-2])[0]
        count=1 if qtype==1 else 0
        response=data[:2]+struct.pack('!HHHHH',0x8180,1,count,0,0)+data[12:end]
        if count:response+=b'\xc0\x0c'+struct.pack('!HHIH',1,1,30,4)+b'\x7f\x00\x00\x01'
        sock.sendto(response,self.client_address)
def free_port():
    with socket.socket() as sock:sock.bind(('127.0.0.1',0));return sock.getsockname()[1]
phone=Server(('127.0.0.1',0),Phone)
direct=http.server.ThreadingHTTPServer(('127.0.0.1',0),Direct)
dns=socketserver.ThreadingUDPServer(('127.0.0.1',0),Dns)
for server in (phone,direct,dns):threading.Thread(target=server.serve_forever,daemon=True).start()
mixed=free_port();control=free_port()
source=Path(sys.argv[1]).read_text()
source=re.sub(r'(- name: [^\n]+\n    type: socks5\n    server:) [^\n]+\n    port: \d+', lambda match: match.group(1)+' 127.0.0.1\n    port: '+str(phone.server_address[1]), source)
settings=f'mixed-port: {mixed}\nexternal-controller: 127.0.0.1:{control}\nmode: rule\nipv6: false\ntun:\n  enable: false\ndns:\n  enable: true\n  ipv6: false\n  enhanced-mode: fake-ip\n  nameserver:\n    - 127.0.0.1:{dns.server_address[1]}\n'
path=Path(sys.argv[1]).parent/'routing-test.yaml';path.write_text(settings+source)
process=subprocess.Popen([sys.argv[2],'-d',str(path.parent/'routing-runtime'),'-f',str(path)],stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
logs=[]
try:
    seen=set()
    startup=''
    deadline=time.monotonic()+8
    with selectors.DefaultSelector() as selector:
        selector.register(process.stdout,selectors.EVENT_READ)
        while len(seen)<2:
            remaining=deadline-time.monotonic()
            if remaining<=0 or not selector.select(remaining):raise RuntimeError('Kernel startup timeout: '+startup[-2000:])
            chunk=os.read(process.stdout.fileno(),65536)
            if not chunk:raise RuntimeError('Kernel failed: '+startup[-2000:])
            startup+=chunk.decode(errors='replace')
            for line in startup.splitlines():
                if 'listening' in line.lower():
                    if ':'+str(mixed) in line:seen.add('mixed')
                    if ':'+str(control) in line:seen.add('control')
    logs.append(startup)
    api=urllib.request.build_opener(urllib.request.ProxyHandler({}))
    route='http://127.0.0.1:'+str(control)+'/proxies/'+urllib.parse.quote('手机代理')
    with api.open(route,timeout=4) as response:group=json.load(response)
    assert group['all']==['Phone-Proxy-LAN'],group
    print('Phone group:',group['all'],flush=True)
    global_route='http://127.0.0.1:'+str(control)+'/proxies/GLOBAL'
    with api.open(global_route,timeout=4) as response:global_group=json.load(response)
    assert global_group['all']==['手机代理','Phone-Proxy-LAN','DIRECT'],global_group
    assert global_group['now']=='手机代理',global_group
    print('Native GLOBAL defaults to phone group',flush=True)
    proxy=urllib.request.build_opener(urllib.request.ProxyHandler({'http':'http://127.0.0.1:'+str(mixed)}))
    for mode,expected in [('rule',['PHONE','DIRECT']),('global',['PHONE','PHONE']),('direct',['DIRECT','DIRECT'])]:
        with api.open(urllib.request.Request('http://127.0.0.1:'+str(control)+'/configs',data=json.dumps({'mode':mode}).encode(),method='PATCH',headers={'Content-Type':'application/json'}),timeout=4) as response:assert response.status==204
        actual=[]
        for host in ('proxy.example','127.0.0.1'):
            # Force the local test proxy even for loopback targets.
            request=urllib.request.Request('http://'+host+':'+str(direct.server_address[1])+'/')
            request.set_proxy('127.0.0.1:'+str(mixed),'http')
            with proxy.open(request,timeout=5) as response:actual.append(response.read().decode())
        print(mode,actual,'expected',expected,flush=True)
        assert actual==expected,(mode,actual)
    print('Native rule/global/direct routing checks passed; existing Clash/TUN configuration untouched',flush=True)
finally:
    process.terminate()
    try:process.wait(timeout=4)
    except subprocess.TimeoutExpired:process.kill();process.wait()
    (path.parent/'routing-test.log').write_text(''.join(logs))
    for server in (phone,direct,dns):server.shutdown();server.server_close()
