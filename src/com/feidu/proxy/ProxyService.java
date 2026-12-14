package com.feidu.proxy;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 前台服务：在手机起一个无认证的 SOCKS5（仅 CONNECT）代理，端口从 1080 起递增。
 * 监听所有网卡：既支持 USB（adb forward 走回环），也支持同一局域网内直连手机 IP。
 * 出站连接由 App 进程发起，按手机当前的系统网络路由转发；
 * 域名使用系统解析器（InetAddress）解析。
 */
public class ProxyService extends Service {
    public static final String ACTION_START = "com.feidu.proxy.action.START";
    public static final String ACTION_STOP = "com.feidu.proxy.action.STOP";
    public static final int DEFAULT_PORT = ClashConfig.DEFAULT_SOCKS_PORT;
    public static final int DEFAULT_SUBSCRIPTION_PORT = SubscriptionServer.DEFAULT_PORT;

    private static volatile boolean running = false;
    private static volatile int proxyPort = DEFAULT_PORT;
    private static volatile int subscriptionPort = DEFAULT_SUBSCRIPTION_PORT;
    public static volatile String lastError = null;

    private static final AtomicInteger connections = new AtomicInteger(0);
    private static final Set<Socket> clients =
            Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());

    private ServerSocket serverSocket;
    private static volatile SubscriptionServer subscriptionServer;
    private static volatile RulesStore subscriptionRules;
    private static volatile SubscriptionSnapshot subscriptionSnapshot;

    private static final class SubscriptionSnapshot {
        final String host;
        final String yaml;
        SubscriptionSnapshot(String host, String yaml) {
            this.host = host;
            this.yaml = yaml;
        }
    }
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public static boolean isRunning() { return running; }
    public static int proxyPort() { return proxyPort; }
    public static int subscriptionPort() { return subscriptionPort; }
    public static int activeConnections() { return connections.get(); }
    public static boolean isSubscriptionRunning() {
        SubscriptionServer server = subscriptionServer;
        return running && server != null && server.isRunning();
    }
    public static String subscriptionHost() {
        SubscriptionSnapshot snapshot = subscriptionSnapshot;
        return snapshot == null ? null : snapshot.host;
    }

    public static void refreshSubscription() throws IOException {
        RulesStore rules = subscriptionRules;
        if (!running || rules == null) return;
        String host = NetworkAddress.lanIpv4();
        subscriptionSnapshot = createSubscriptionSnapshot(host, proxyPort, rules.load());
    }

    private static SubscriptionSnapshot createSubscriptionSnapshot(String host, int port, String rules) throws IOException {
        return new SubscriptionSnapshot(host, host == null ? null : ClashConfig.generate(host, port, rules));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent == null || intent.getAction() == null)
                ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopProxy();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(1, buildNotification());
        startProxy();
        if (!running) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(1, buildNotification());
        return START_STICKY;
    }

    private synchronized void startProxy() {
        if (running) return;
        lastError = null;
        ServerSocket ss = null;
        SubscriptionServer http = null;
        String stage = "SOCKS5（从 :" + DEFAULT_PORT + " 起）";
        try {
            // 监听 0.0.0.0：USB(adb forward) 与局域网直连都可用
            ss = PortListener.bind(DEFAULT_PORT, 50);
            int boundProxyPort = ss.getLocalPort();
            stage = "订阅规则";
            final RulesStore rules = new RulesStore(this);
            String ruleText = rules.load();
            String host = NetworkAddress.lanIpv4();
            subscriptionSnapshot = createSubscriptionSnapshot(host, boundProxyPort, ruleText);
            http = new SubscriptionServer(new SubscriptionServer.ConfigProvider() {
                @Override public String config() throws IOException {
                    SubscriptionSnapshot snapshot = subscriptionSnapshot;
                    if (snapshot == null) throw new IOException("订阅未生成");
                    if (snapshot.yaml == null) throw new IOException("订阅未生成");
                    return snapshot.yaml;
                }
            });
            stage = "HTTP 订阅（从 :" + DEFAULT_SUBSCRIPTION_PORT + " 起）";
            http.start(DEFAULT_SUBSCRIPTION_PORT);
            serverSocket = ss;
            subscriptionServer = http;
            subscriptionRules = rules;
            proxyPort = boundProxyPort;
            subscriptionPort = http.port();
        } catch (IOException e) {
            if (http != null) http.stop();
            try { if (ss != null) ss.close(); } catch (IOException ignored) {}
            subscriptionSnapshot = null;
            subscriptionRules = null;
            running = false;
            lastError = "启动失败（" + stage + "）：" + e.getMessage();
            return;
        }
        final ServerSocket listener = serverSocket;
        running = true;
        acquireLocks();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                while (running) {
                    try {
                        Socket s = listener.accept();
                        clients.add(s);
                        connections.incrementAndGet();
                        Thread h = new Thread(new ClientHandler(s), "socks5-client");
                        h.setDaemon(true);
                        h.start();
                    } catch (IOException e) {
                        if (!running) break;
                    }
                }
            }
        }, "socks5-accept");
        t.setDaemon(true);
        t.start();
    }

    private synchronized void stopProxy() {
        running = false;
        releaseLocks();
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) {}
        serverSocket = null;
        if (subscriptionServer != null) subscriptionServer.stop();
        subscriptionServer = null;
        subscriptionSnapshot = null;
        subscriptionRules = null;
        for (Socket s : clients) {
            try { s.close(); } catch (IOException ignored) {}
        }
        clients.clear();
    }

    private void finishClient(Socket s) {
        clients.remove(s);
        connections.decrementAndGet();
        try { s.close(); } catch (IOException ignored) {}
    }

    /** 锁屏后保持 CPU 与 Wi-Fi 活跃，避免手机休眠导致代理不可达 */
    private void acquireLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phoneproxy:cpu");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        } catch (Throwable ignored) {}
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int mode = Build.VERSION.SDK_INT >= 29
                    ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            wifiLock = wm.createWifiLock(mode, "phoneproxy:wifi");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        } catch (Throwable ignored) {}
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
        wakeLock = null;
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Throwable ignored) {}
        wifiLock = null;
    }

    private final class ClientHandler implements Runnable {
        private final Socket client;

        ClientHandler(Socket client) {
            this.client = client;
        }

        @Override public void run() {
            Socket target = null;
            try {
                InputStream in = client.getInputStream();
                OutputStream out = client.getOutputStream();

                // 握手：VER NMETHODS METHODS...
                if (in.read() != 0x05) return;
                int nMethods = in.read();
                if (nMethods <= 0) return;
                for (int i = 0; i < nMethods; i++) in.read();
                out.write(new byte[] {0x05, 0x00}); // 无认证
                out.flush();

                // 请求：VER CMD RSV ATYP DST.ADDR DST.PORT
                if (in.read() != 0x05) return;
                int cmd = in.read();
                in.read(); // RSV
                int atyp = in.read();
                if (atyp == -1) return;

                String host;
                if (atyp == 0x01) {
                    byte[] b = new byte[4];
                    readFully(in, b);
                    host = InetAddress.getByAddress(b).getHostAddress();
                } else if (atyp == 0x04) {
                    byte[] b = new byte[16];
                    readFully(in, b);
                    host = InetAddress.getByAddress(b).getHostAddress();
                } else if (atyp == 0x03) {
                    int len = in.read();
                    if (len <= 0) return;
                    byte[] b = new byte[len];
                    readFully(in, b);
                    host = new String(b, "ISO-8859-1");
                } else {
                    replyError(out, 0x08); // address type not supported
                    return;
                }
                int port = (in.read() << 8) | in.read();
                if (port <= 0) return;

                if (cmd != 0x01) {
                    replyError(out, 0x07); // command not supported（只支持 CONNECT）
                    return;
                }

                target = new Socket();
                target.setTcpNoDelay(true);
                InetAddress[] addrs = InetAddress.getAllByName(host); // 使用手机系统 DNS
                IOException last = null;
                boolean connected = false;
                for (InetAddress a : addrs) {
                    try {
                        target.connect(new InetSocketAddress(a, port), 10000);
                        connected = true;
                        break;
                    } catch (IOException e) {
                        last = e;
                    }
                }
                if (!connected) {
                    throw last != null ? last : new IOException("connect failed");
                }

                // 成功应答
                byte[] local = target.getLocalAddress().getAddress();
                if (local.length == 4) {
                    out.write(new byte[] {0x05, 0x00, 0x00, 0x01,
                            local[0], local[1], local[2], local[3],
                            (byte) (target.getLocalPort() >> 8), (byte) target.getLocalPort()});
                } else {
                    out.write(new byte[] {0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
                }
                out.flush();

                relay(client, target);
            } catch (Throwable t) {
                if (target == null) {
                    try { replyError(client.getOutputStream(), 0x01); } catch (Throwable ignored) {}
                }
            } finally {
                try { if (target != null) target.close(); } catch (IOException ignored) {}
                finishClient(client);
            }
        }
    }

    private static void relay(final Socket a, final Socket b) throws InterruptedException {
        Thread up = new Thread(new Runnable() {
            @Override public void run() { pipe(a, b); }
        }, "relay-up");
        Thread down = new Thread(new Runnable() {
            @Override public void run() { pipe(b, a); }
        }, "relay-down");
        up.setDaemon(true);
        down.setDaemon(true);
        up.start();
        down.start();
        up.join();
        down.join();
    }

    private static void pipe(Socket from, Socket to) {
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n == 0) continue;
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (Throwable ignored) {
        } finally {
            try { to.shutdownOutput(); } catch (Throwable ignored) {}
        }
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new IOException("unexpected EOF");
            off += n;
        }
    }

    private static void replyError(OutputStream out, int rep) {
        try {
            out.write(new byte[] {0x05, (byte) rep, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
            out.flush();
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(
                "proxy", "飞渡", NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "proxy")
                .setContentTitle(running ? "飞渡运行中" : "飞渡启动中")
                .setContentText(running ? "socks5://127.0.0.1:" + proxyPort : "正在选择可用端口")
                .setSmallIcon(R.drawable.ic_proxy_notification)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    @Override public void onDestroy() {
        stopProxy();
        super.onDestroy();
    }
}
