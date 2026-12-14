package com.feidu.proxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

final class ClashConfig {
    static final int DEFAULT_SOCKS_PORT = 1080;
    private static final int MAX_RULE_BYTES = 512 * 1024;

    private ClashConfig() {}

    static String readRules(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (bytes.size() + count > MAX_RULE_BYTES) throw new IOException("规则文件不能超过 512 KB");
            bytes.write(buffer, 0, count);
        }
        return extractRules(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
    }

    static String extractRules(String yaml) throws IOException {
        StringBuilder rules = new StringBuilder("rules:\n");
        boolean inside = false;
        boolean fallback = false;
        int count = 0;
        for (String line : yaml.replace("\uFEFF", "").split("\r?\n")) {
            String text = line.trim();
            if (!inside) {
                if (text.matches("rules:\\s*(#.*)?")) inside = true;
                continue;
            }
            if (text.isEmpty() || text.startsWith("#")) continue;
            if (!Character.isWhitespace(line.charAt(0)) && !text.startsWith("-")) break;
            if (!text.startsWith("- ")) throw new IOException("rules 必须是规则列表");
            String rule = text.substring(2).trim();
            if ((rule.startsWith("\"") && rule.endsWith("\""))
                    || (rule.startsWith("'") && rule.endsWith("'"))) {
                rule = rule.substring(1, rule.length() - 1);
            }
            String[] parts = rule.split(",", -1);
            if ("MATCH".equals(parts[0])) {
                if (parts.length != 2 || !"DIRECT".equals(parts[1])) {
                    throw new IOException("兜底规则必须是 MATCH,DIRECT");
                }
                fallback = true;
                continue;
            }
            if (fallback) throw new IOException("MATCH,DIRECT 必须放在规则末尾");
            if (parts.length != 3 || parts[2].trim().isEmpty()) {
                throw new IOException("规则需要包含类型、匹配项和目标");
            }
            String type = parts[0];
            if ("DOMAIN".equals(type) || "DOMAIN-WILDCARD".equals(type)) {
                if (!parts[1].matches("[A-Za-z0-9*_.-]+")) throw new IOException("域名规则格式错误");
            } else if ("IP-CIDR".equals(type) || "IP-CIDR6".equals(type)) {
                validateNetwork(parts[1], "IP-CIDR6".equals(type));
            } else {
                throw new IOException("仅支持域名和 IP 网段规则");
            }
            // 保留显式直连规则，其余目标统一映射到当前手机代理。
            String target = "DIRECT".equals(parts[2].trim()) ? "DIRECT" : "手机代理";
            rules.append("  - ").append(type).append(',').append(parts[1]).append(',').append(target).append('\n');
            count++;
        }
        if (!inside || count == 0 || !fallback) throw new IOException("文件需要包含分流规则和 MATCH,DIRECT");
        return rules.append("  - MATCH,DIRECT\n").toString();
    }

    private static void validateNetwork(String network, boolean ipv6) throws IOException {
        try {
            String[] pieces = network.split("/", -1);
            if (pieces.length != 2) throw new IllegalArgumentException();
            int prefix = Integer.parseInt(pieces[1]);
            if (prefix < 0 || prefix > (ipv6 ? 128 : 32)) throw new IllegalArgumentException();
            if (ipv6) {
                if (!pieces[0].matches("[0-9A-Fa-f:.]+")
                        || !(InetAddress.getByName(pieces[0]) instanceof Inet6Address)) {
                    throw new IllegalArgumentException();
                }
            } else {
                String[] octets = pieces[0].split("\\.", -1);
                if (octets.length != 4) throw new IllegalArgumentException();
                for (String octet : octets) {
                    if (!octet.matches("[0-9]{1,3}") || Integer.parseInt(octet) > 255) {
                        throw new IllegalArgumentException();
                    }
                }
            }
        } catch (Exception invalid) {
            throw new IOException("IP 网段格式错误：" + network);
        }
    }

    static String generate(String host, int port, String rules) throws IOException {
        if (host == null || !host.matches("[0-9.]+")) throw new IOException("请先连接 Wi-Fi，获取局域网地址");
        if (port < 1 || port > 65535) throw new IOException("代理端口必须在 1–65535 之间");
        validateNetwork(host + "/32", false);
        String node = "127.0.0.1".equals(host) ? "Phone-Proxy" : "Phone-Proxy-LAN";
        return "proxies:\n  - name: " + node + "\n    type: socks5\n    server: " + host
                + "\n    port: " + port + "\n    udp: false\n\n"
                + "proxy-groups:\n  - name: GLOBAL\n    type: select\n    proxies:\n"
                + "      - 手机代理\n      - " + node + "\n      - DIRECT\n"
                + "  - name: 手机代理\n    type: select\n    proxies:\n      - " + node
                + "\n\n" + rules;
    }
}
