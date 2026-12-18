package com.rawreader.core.client;

import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.util.RrpException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** rr://host[:port]/path、rr+tcp://、rr+udp:// 地址解析。 */
public final class RrpUrl {
    public String scheme; // "tcp" | "udp"
    public String host;
    public int port;
    public String path; // 以 / 开头，已做百分号解码

    public static boolean isRrpUrl(String url) {
        if (url == null) return false;
        String s = url.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("rr://") || s.startsWith("rr+tcp://") || s.startsWith("rr+udp://");
    }

    public static RrpUrl parse(String url) throws RrpException {
        if (url == null) throw new RrpException("空地址");
        String s = url.trim();
        int idx = s.indexOf("://");
        if (idx <= 0) throw new RrpException("地址必须以 rr:// 开头");
        String schemePart = s.substring(0, idx).toLowerCase(Locale.ROOT);
        String scheme;
        if (schemePart.equals("rr") || schemePart.equals("rr+tcp")) scheme = "tcp";
        else if (schemePart.equals("rr+udp")) scheme = "udp";
        else throw new RrpException("不支持的地址协议: " + schemePart);
        String rest = s.substring(idx + 3);
        int slash = rest.indexOf('/');
        String authority = slash >= 0 ? rest.substring(0, slash) : rest;
        String path = slash >= 0 ? rest.substring(slash) : "/";
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int hash = path.indexOf('#');
        if (hash >= 0) path = path.substring(0, hash);
        if (authority.isEmpty()) throw new RrpException("缺少主机名");
        String host;
        int port = ServerEngine.DEFAULT_PORT;
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            if (close < 0) throw new RrpException("IPv6 地址格式错误");
            host = authority.substring(1, close);
            if (close + 1 < authority.length() && authority.charAt(close + 1) == ':') {
                port = parsePort(authority.substring(close + 2));
            }
        } else {
            int colon = authority.lastIndexOf(':');
            if (colon >= 0) {
                host = authority.substring(0, colon);
                port = parsePort(authority.substring(colon + 1));
            } else {
                host = authority;
            }
        }
        if (host.isEmpty()) throw new RrpException("缺少主机名");
        RrpUrl u = new RrpUrl();
        u.scheme = scheme;
        u.host = host;
        u.port = port;
        u.path = percentDecode(path.isEmpty() ? "/" : path);
        return u;
    }

    private static int parsePort(String s) throws RrpException {
        try {
            int p = Integer.parseInt(s);
            if (p < 1 || p > 65535) throw new NumberFormatException();
            return p;
        } catch (NumberFormatException e) {
            throw new RrpException("端口无效: " + s);
        }
    }

    public static String percentDecode(String s) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public String baseUrl() {
        return "rr://" + (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
    }

    public String url() {
        return baseUrl() + path;
    }
}
