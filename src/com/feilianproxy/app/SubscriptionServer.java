package com.feilianproxy.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class SubscriptionServer {
    static final int DEFAULT_PORT = 8080;
    interface ConfigProvider { String config() throws IOException; }

    private final ConfigProvider provider;
    private final Set<Socket> clients = Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());
    private ServerSocket server;
    private ThreadPoolExecutor workers;

    SubscriptionServer(ConfigProvider provider) { this.provider = provider; }

    synchronized void start(int port) throws IOException {
        if (isRunning()) return;
        final ServerSocket listener = new ServerSocket();
        try {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(port), 16);
        } catch (IOException failure) {
            listener.close();
            throw failure;
        }
        final ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(16), new ThreadFactory() {
                    @Override public Thread newThread(Runnable work) {
                        Thread thread = new Thread(work, "subscription-client");
                        thread.setDaemon(true);
                        return thread;
                    }
                });
        server = listener;
        workers = pool;
        Thread accept = new Thread(new Runnable() {
            @Override public void run() {
                while (!listener.isClosed()) {
                    try {
                        final Socket client = listener.accept();
                        clients.add(client);
                        try {
                            pool.execute(new Runnable() {
                                @Override public void run() { handle(client); }
                            });
                        } catch (RejectedExecutionException busy) {
                            close(client);
                        }
                    } catch (IOException stopped) {
                        break;
                    }
                }
            }
        }, "subscription-accept");
        accept.setDaemon(true);
        accept.start();
    }

    synchronized boolean isRunning() { return server != null && !server.isClosed(); }

    synchronized int port() { return server == null ? -1 : server.getLocalPort(); }

    synchronized void stop() {
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        server = null;
        if (workers != null) workers.shutdownNow();
        workers = null;
        for (Socket client : clients) close(client);
    }

    private void handle(Socket client) {
        try {
            client.setSoTimeout(3000);
            InputStream input = client.getInputStream();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            String request = readLine(input, 2048, deadline);
            if (request == null) return;
            String[] parts = request.split(" ", -1);
            int total = 0;
            String header;
            while ((header = readLine(input, 2048, deadline)) != null && !header.isEmpty()) {
                total += header.length();
                if (total > 8192) throw new IOException("request headers too large");
            }
            if (parts.length != 3 || !parts[2].startsWith("HTTP/1.")) {
                respond(client, 400, "Bad Request", "请求格式错误", false, false);
                return;
            }
            boolean head = "HEAD".equals(parts[0]);
            if (!head && !"GET".equals(parts[0])) {
                respond(client, 405, "Method Not Allowed", "仅支持 GET 和 HEAD", false, false);
                return;
            }
            String path = parts[1].split("\\?", 2)[0];
            if (!"/subscribe".equals(path)) {
                respond(client, 404, "Not Found", "订阅地址为 /subscribe", head, false);
                return;
            }
            try {
                String config = provider.config();
                respond(client, 200, "OK", config, head, true);
            } catch (IOException unavailable) {
                respond(client, 503, "Service Unavailable", "订阅暂不可用，请检查手机网络和规则文件", head, false);
            }
        } catch (IOException ignored) {
        } finally {
            close(client);
        }
    }

    private static String readLine(InputStream input, int limit, long deadline) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != -1) {
            if (System.nanoTime() > deadline) throw new IOException("request timeout");
            if (value == '\n') break;
            if (bytes.size() >= limit) throw new IOException("request line too long");
            if (value != '\r') bytes.write(value);
        }
        return value == -1 && bytes.size() == 0 ? null : new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static void respond(Socket client, int code, String reason, String text,
            boolean head, boolean yaml) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + (yaml ? "application/yaml" : "text/plain") + "; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\nCache-Control: no-store\r\nConnection: close\r\n"
                + (yaml ? "Content-Disposition: inline; filename=phone-vpn.yaml\r\n" : "")
                + (code == 405 ? "Allow: GET, HEAD\r\n" : "") + "\r\n";
        OutputStream output = client.getOutputStream();
        output.write(headers.getBytes(StandardCharsets.US_ASCII));
        if (!head) output.write(body);
        output.flush();
    }

    private void close(Socket client) {
        clients.remove(client);
        try { client.close(); } catch (IOException ignored) {}
    }
}
