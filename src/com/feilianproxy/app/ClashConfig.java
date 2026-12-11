package com.feilianproxy.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

final class ClashConfig {
    static final int SOCKS_PORT = 1080;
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
        yaml = extractSpeedSection(yaml);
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
            if (parts.length != 3 || !("手机飞连".equals(parts[2])
                    || "Phone-VPN".equals(parts[2]) || "Phone-VPN-LAN".equals(parts[2]))) {
                throw new IOException("规则目标必须是手机飞连或手机代理节点");
            }
            String type = parts[0];
            if ("DOMAIN".equals(type) || "DOMAIN-WILDCARD".equals(type)) {
                if (!parts[1].matches("[A-Za-z0-9*_.-]+")) throw new IOException("域名规则格式错误");
            } else if ("IP-CIDR".equals(type) || "IP-CIDR6".equals(type)) {
                validateNetwork(parts[1], "IP-CIDR6".equals(type));
            } else {
                throw new IOException("仅支持极速域名和 IP 网段规则");
            }
            rules.append("  - ").append(type).append(',').append(parts[1]).append(",手机飞连\n");
            count++;
        }
        if (!inside || count == 0 || !fallback) throw new IOException("文件需要包含极速规则和 MATCH,DIRECT");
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

    private static String extractSpeedSection(String yaml) {
        // 兼容此前导出的三选项订阅，导入时只保留其中的极速规则。
        boolean subRules = false;
        boolean inside = false;
        StringBuilder selected = new StringBuilder("rules:\n");
        for (String line : yaml.split("\r?\n")) {
            if (line.trim().equals("sub-rules:")) { subRules = true; continue; }
            if (!subRules) continue;
            if (line.equals("  极速规则:")) { inside = true; continue; }
            if (!inside) continue;
            if (!line.trim().isEmpty() && !line.startsWith("    ")) break;
            selected.append(line.replaceFirst("^  ", "")
                    .replace(",全局", ",手机飞连").replace("MATCH,直连", "MATCH,DIRECT")).append('\n');
        }
        return inside ? selected.toString() : yaml;
    }

    static String generate(String host, String rules) throws IOException {
        if (host == null || !host.matches("[0-9.]+")) throw new IOException("请先连接 Wi-Fi，获取局域网地址");
        validateNetwork(host + "/32", false);
        String node = "127.0.0.1".equals(host) ? "Phone-VPN" : "Phone-VPN-LAN";
        return "proxies:\n  - name: " + node + "\n    type: socks5\n    server: " + host
                + "\n    port: " + SOCKS_PORT + "\n    udp: false\n\n"
                + "proxy-groups:\n  - name: GLOBAL\n    type: select\n    proxies:\n"
                + "      - 手机飞连\n      - " + node + "\n      - DIRECT\n"
                + "  - name: 手机飞连\n    type: select\n    proxies:\n      - " + node
                + "\n\n" + rules;
    }
}
