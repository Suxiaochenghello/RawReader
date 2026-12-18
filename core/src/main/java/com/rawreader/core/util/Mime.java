package com.rawreader.core.util;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class Mime {
    private static final Map<String, String> MAP = new HashMap<>();

    static {
        MAP.put("html", "text/html; charset=utf-8");
        MAP.put("htm", "text/html; charset=utf-8");
        MAP.put("css", "text/css; charset=utf-8");
        MAP.put("js", "application/javascript; charset=utf-8");
        MAP.put("mjs", "application/javascript; charset=utf-8");
        MAP.put("json", "application/json; charset=utf-8");
        MAP.put("txt", "text/plain; charset=utf-8");
        MAP.put("md", "text/markdown; charset=utf-8");
        MAP.put("xml", "application/xml; charset=utf-8");
        MAP.put("svg", "image/svg+xml");
        MAP.put("png", "image/png");
        MAP.put("jpg", "image/jpeg");
        MAP.put("jpeg", "image/jpeg");
        MAP.put("gif", "image/gif");
        MAP.put("webp", "image/webp");
        MAP.put("ico", "image/x-icon");
        MAP.put("wasm", "application/wasm");
        MAP.put("woff", "font/woff");
        MAP.put("woff2", "font/woff2");
        MAP.put("ttf", "font/ttf");
        MAP.put("otf", "font/otf");
        MAP.put("mp3", "audio/mpeg");
        MAP.put("wav", "audio/wav");
        MAP.put("ogg", "audio/ogg");
        MAP.put("mp4", "video/mp4");
        MAP.put("webm", "video/webm");
        MAP.put("pdf", "application/pdf");
        MAP.put("zip", "application/zip");
    }

    private Mime() {
    }

    public static String of(String name) {
        int i = name.lastIndexOf('.');
        if (i >= 0 && i + 1 < name.length()) {
            String ext = name.substring(i + 1).toLowerCase(Locale.ROOT);
            String m = MAP.get(ext);
            if (m != null) return m;
        }
        return "application/octet-stream";
    }
}
