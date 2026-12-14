package com.feidu.proxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

public final class SubscriptionTest {
    private static final class Response {
        final int status;
        final byte[] body;
        final long length;
        final String cacheControl;
        final String disposition;
        Response(HttpURLConnection connection) throws IOException {
            status = connection.getResponseCode();
            length = connection.getContentLengthLong();
            cacheControl = connection.getHeaderField("Cache-Control");
            disposition = connection.getHeaderField("Content-Disposition");
            InputStream input = status < 400 ? connection.getInputStream() : connection.getErrorStream();
            body = input == null ? new byte[0] : read(input);
        }
        String text() { return new String(body, StandardCharsets.UTF_8); }
    }

    private static Response request(int port, String method, String path) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + path).openConnection();
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(5000);
        connection.setRequestMethod(method);
        try { return new Response(connection); }
        finally { connection.disconnect(); }
    }

    private static byte[] read(InputStream input) throws IOException {
        try (InputStream stream = input) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = stream.read(buffer)) != -1) bytes.write(buffer, 0, count);
            return bytes.toByteArray();
        }
    }

    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }

    private static String generate(Path source, String host, int port) throws IOException {
        try (InputStream input = Files.newInputStream(source)) {
            return ClashConfig.generate(host, port, ClashConfig.readRules(input));
        }
    }

    private static void checkPortFallback(Path source) throws IOException {
        ServerSocket[] occupied = PortListenerTest.occupiedRange();
        int firstPort = occupied[0].getLocalPort();
        try (ServerSocket first = occupied[0]; ServerSocket second = occupied[1];
                ServerSocket available = occupied[2]) {
            available.close();
            try (ServerSocket proxy = PortListener.bind(firstPort, 50)) {
                final String yaml = generate(source, "192.0.2.10", proxy.getLocalPort());
                SubscriptionServer subscription = new SubscriptionServer(() -> yaml);
                try {
                    subscription.start(firstPort);
                    check(proxy.getLocalPort() == firstPort + 2, "Proxy increments past consecutive occupied ports");
                    check(subscription.port() > proxy.getLocalPort(), "Subscription skips occupied proxy port too");
                    Response response = request(subscription.port(), "GET", "/subscribe");
                    check(response.status == 200 && response.text().contains("    port: " + proxy.getLocalPort() + "\n"),
                            "Fallback subscription serves the actual proxy port");
                    check(request(subscription.port(), "GET", "/subscribe").text().equals(yaml), "Fallback subscription endpoint");
                    check(!first.isClosed() && !second.isClosed(), "Occupied listeners remain intact");
                } finally {
                    subscription.stop();
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        String mapped = ClashConfig.extractRules("rules:\n"
                + "  - DOMAIN,proxy.example,Custom-Upstream\n"
                + "  - DOMAIN,direct.example,DIRECT\n"
                + "  - MATCH,DIRECT\n");
        check(mapped.contains("  - DOMAIN,proxy.example,手机代理\n"), "Import arbitrary proxy group as phone proxy");
        check(mapped.contains("  - DOMAIN,direct.example,DIRECT\n"), "Explicit direct rule stays direct");
        boolean missingTarget = false;
        try { ClashConfig.extractRules("rules:\n  - DOMAIN,proxy.example,\n  - MATCH,DIRECT\n"); }
        catch (IOException expected) { missingTarget = true; }
        check(missingTarget, "Reject rules without a target");
        final Path source = Paths.get(args[1]);
        byte[] original = Files.readAllBytes(Paths.get(args[0]));
        Files.write(source, original);
        checkPortFallback(source);
        final AtomicReference<String> address = new AtomicReference<>("192.0.2.10");
        final AtomicInteger proxyPort = new AtomicInteger(ClashConfig.DEFAULT_SOCKS_PORT);
        final AtomicReference<String> cached = new AtomicReference<>(generate(source, address.get(), proxyPort.get()));
        SubscriptionServer server = new SubscriptionServer(() -> {
            String config = cached.get();
            if (config == null) throw new IOException("订阅未生成");
            return config;
        });
        ExecutorService concurrent = Executors.newFixedThreadPool(4);
        try {
            server.start(0);
            final int port = server.port();
            Response get = request(port, "GET", "/subscribe");
            check(get.status == 200 && get.text().contains("server: 192.0.2.10"), "GET subscription");
            check(get.length == get.body.length, "UTF-8 Content-Length");
            check("no-store".equals(get.cacheControl), "Fresh subscription response");
            String importedRules = ClashConfig.extractRules(get.text());
            try (InputStream input = Files.newInputStream(Paths.get(args[0]))) {
                check(importedRules.equals(ClashConfig.readRules(input)), "Import generated subscription without losing routing rules");
            }
            check(get.text().contains("  - name: GLOBAL\n") && get.text().contains("  - name: 手机代理\n"),
                    "Standard GLOBAL and phone proxy groups");
            check(!get.text().contains("listeners:") && !get.text().contains("sub-rules:"), "Native routing without local mode proxies");
            check(get.text().endsWith("  - MATCH,DIRECT\n"), "Rule mode uses imported rules and direct fallback");
            check(get.disposition.contains("phone-proxy.yaml"), "Single subscription filename");
            if (args.length > 2) Files.write(Paths.get(args[2]), get.body);
            Response head = request(port, "HEAD", "/subscribe");
            check(head.status == 200 && head.body.length == 0 && head.length == get.length, "HEAD semantics");
            check(request(port, "GET", "/subscribe?version=2").status == 200, "Query string");
            check(request(port, "GET", "/missing").status == 404, "Unknown endpoint");
            check(request(port, "POST", "/subscribe").status == 405, "Unsupported method");
            try (Socket client = new Socket("127.0.0.1", port)) {
                client.setSoTimeout(5000);
                client.getOutputStream().write("GET /subscribe\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                check(new String(read(client.getInputStream()), StandardCharsets.UTF_8).startsWith("HTTP/1.1 400"), "Malformed request");
            }
            List<Future<Boolean>> downloads = new ArrayList<>();
            for (int index = 0; index < 8; index++) {
                downloads.add(concurrent.submit(() -> request(port, "GET", "/subscribe").status == 200));
            }
            for (Future<Boolean> download : downloads) check(download.get(), "Concurrent downloads");
            String rules = new String(original, StandardCharsets.UTF_8)
                    .replace("  - MATCH,DIRECT", "  - DOMAIN,subscription-update.example,手机代理\n  - MATCH,DIRECT");
            Files.write(source, rules.getBytes(StandardCharsets.UTF_8));
            address.set("192.0.2.11");
            check(!request(port, "GET", "/subscribe").text().contains("subscription-update.example"),
                    "Requests return cache without regenerating rules");
            proxyPort.set(1083);
            cached.set(generate(source, address.get(), proxyPort.get()));
            Response updated = request(port, "GET", "/subscribe");
            check(updated.text().contains("subscription-update.example")
                    && updated.text().contains("server: 192.0.2.11")
                    && updated.text().contains("    port: 1083\n"), "Live rules, address and proxy port update");
            check(updated.text().contains("  - name: GLOBAL\n") && updated.text().contains("  - name: 手机代理\n"),
                    "Standard groups retained after rules update");
            Files.write(source, "rules:\n  - IP-CIDR,invalid,手机代理\n  - MATCH,DIRECT\n".getBytes(StandardCharsets.UTF_8));
            boolean invalid = false;
            try { cached.set(generate(source, address.get(), proxyPort.get())); }
            catch (IOException expected) { invalid = true; }
            check(invalid && request(port, "GET", "/subscribe").status == 200, "Invalid update preserves cached rules");
            String previous = cached.get();
            cached.set(null);
            check(request(port, "GET", "/subscribe").status == 503, "Missing cached subscription");
            cached.set(previous);
            Files.write(source, original);
            check(request(port, "GET", "/subscribe").status == 200, "Recover after invalid rules");
            SubscriptionServer second = new SubscriptionServer(() -> "rules: []");
            try {
                second.start(port);
                check(second.port() > port && request(second.port(), "GET", "/subscribe").text().equals("rules: []"),
                        "Subscription increments past occupied port");
                check(request(port, "GET", "/subscribe").status == 200, "Original subscription remains available");
            } finally { second.stop(); }
            server.stop();
            check(!server.isRunning(), "Stop server");
            boolean closed = false;
            try (Socket ignored = new Socket("127.0.0.1", port)) {}
            catch (IOException expected) { closed = true; }
            check(closed, "Release listening port");
            server.start(port);
            check(request(port, "GET", "/subscribe").status == 200, "Restart on same port");
            System.out.println("Subscription checks passed: port fallback, actual proxy port, single URL, native groups, generic rules, HTTP, cache, updates, stop/restart");
        } finally {
            concurrent.shutdownNow();
            server.stop();
        }
    }
}
