package com.feidu.proxy;

import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Locale;

/** 从指定端口开始绑定；仅在端口已被占用时依次递增。 */
final class PortListener {
    private PortListener() {}

    static ServerSocket bind(int firstPort, int backlog) throws IOException {
        if (firstPort < 0 || firstPort > 65535) {
            throw new IllegalArgumentException("端口必须在 0–65535 之间");
        }
        for (int port = firstPort; ; port++) {
            ServerSocket listener = new ServerSocket();
            boolean bound = false;
            try {
                listener.setReuseAddress(true);
                listener.bind(new InetSocketAddress(port), backlog);
                bound = true;
                return listener;
            } catch (BindException failure) {
                if (!isAddressInUse(failure)) throw failure;
                if (port == 65535) {
                    throw new IOException("从 " + firstPort + " 到 65535 没有可用端口", failure);
                }
            } finally {
                if (!bound) {
                    try { listener.close(); } catch (IOException ignored) {}
                }
            }
        }
    }

    static boolean isAddressInUse(BindException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase(Locale.ROOT);
                if (normalized.contains("eaddrinuse") || normalized.contains("address already in use")) {
                    return true;
                }
            }
        }
        return false;
    }
}
