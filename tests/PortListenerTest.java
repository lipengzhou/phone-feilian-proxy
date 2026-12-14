package com.feidu.proxy;

import java.io.IOException;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;

public final class PortListenerTest {
    private static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }

    // 保留三个连续端口，测试时只释放最后一个，确保真实制造连续占用。
    static ServerSocket[] occupiedRange() throws IOException {
        for (int attempt = 0; attempt < 100; attempt++) {
            ServerSocket[] sockets = new ServerSocket[3];
            boolean reserved = false;
            try {
                sockets[0] = new ServerSocket(0);
                int port = sockets[0].getLocalPort();
                if (port > 65533) continue;
                sockets[1] = new ServerSocket(port + 1);
                sockets[2] = new ServerSocket(port + 2);
                reserved = true;
                return sockets;
            } catch (BindException occupied) {
                if (!PortListener.isAddressInUse(occupied)) throw occupied;
            } finally {
                if (!reserved) {
                    for (ServerSocket socket : sockets) if (socket != null) socket.close();
                }
            }
        }
        throw new IOException("无法为测试保留连续端口");
    }

    public static void main(String[] args) throws Exception {
        ServerSocket[] occupied = occupiedRange();
        int firstPort = occupied[0].getLocalPort();
        try (ServerSocket first = occupied[0]; ServerSocket second = occupied[1];
                ServerSocket available = occupied[2]) {
            available.close();
            try (ServerSocket listener = PortListener.bind(firstPort, 50)) {
                check(listener.getLocalPort() == firstPort + 2, "Increment past two occupied ports");
                try (Socket client = new Socket("127.0.0.1", listener.getLocalPort());
                        Socket accepted = listener.accept()) {
                    client.getOutputStream().write(42);
                    accepted.setSoTimeout(2000);
                    check(accepted.getInputStream().read() == 42, "Fallback listener accepts traffic");
                }
                check(!first.isClosed() && !second.isClosed(), "Existing listeners stay open");
            }
        }
        try (ServerSocket listener = PortListener.bind(firstPort, 50)) {
            check(listener.getLocalPort() == firstPort, "Use initial port after it is released");
        }

        check(PortListener.isAddressInUse(new BindException("Address already in use")), "Desktop bind error");
        check(PortListener.isAddressInUse(new BindException("bind failed: EADDRINUSE (Address already in use)")),
                "Android bind error");
        check(!PortListener.isAddressInUse(new BindException("bind failed: EACCES (Permission denied)")),
                "Permission failures do not trigger port fallback");
        check(!PortListener.isAddressInUse(new BindException("Cannot assign requested address")),
                "Other bind failures do not trigger port fallback");

        ServerSocket maximum = null;
        try {
            try { maximum = new ServerSocket(65535); }
            catch (BindException occupiedMaximum) {
                if (!PortListener.isAddressInUse(occupiedMaximum)) throw occupiedMaximum;
            }
            boolean exhausted = false;
            try (ServerSocket ignored = PortListener.bind(65535, 50)) {}
            catch (IOException failure) {
                exhausted = failure.getMessage().contains("没有可用端口") && failure.getCause() instanceof BindException;
            }
            check(exhausted, "Stop at port 65535 without wrapping");
        } finally {
            if (maximum != null) maximum.close();
        }
        System.out.println("Port checks passed: consecutive conflicts, live traffic, released port, error classification, upper limit");
    }
}
