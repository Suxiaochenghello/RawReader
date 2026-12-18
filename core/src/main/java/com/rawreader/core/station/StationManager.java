package com.rawreader.core.station;

import com.rawreader.core.crypto.HybridCrypto;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.store.StationStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** 快速建站 / 自定义建站 / 启动站点。 */
public final class StationManager {
    public static final String TEMPLATE_RES = "/com/rawreader/core/template/main.html";

    private StationManager() {
    }

    public static String safeName(String name) {
        if (name == null || name.trim().isEmpty()) return "site";
        String s = name.trim().replaceAll("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]", "_");
        return s.isEmpty() ? "site" : s;
    }

    public static File newQuickSiteDir(File sitesRoot, String name) {
        File dir = new File(sitesRoot, safeName(name) + "-" + Long.toString(System.currentTimeMillis(), 36));
        return dir;
    }

    /** 快速建站：用内置模板在 dir 下生成 main.html。 */
    public static void writeQuickTemplate(File dir, String title) throws IOException {
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建目录: " + dir);
        String html = readResource(TEMPLATE_RES);
        html = html.replace("{{TITLE}}", escapeHtml(title == null || title.trim().isEmpty() ? "我的站点" : title.trim()));
        writeString(new File(dir, "main.html"), html);
    }

    /** 自定义建站校验：目录存在且根目录有 main.html。 */
    public static void validateCustomSite(File dir) throws IOException {
        if (dir == null || !dir.exists() || !dir.isDirectory()) throw new IOException("站点目录不存在: " + dir);
        File main = new File(dir, "main.html");
        if (!main.isFile()) throw new IOException("目录根下缺少 main.html，无法作为站点主页");
    }

    public static KeyBundle ensureServerKeys(StationStore.Station st) {
        KeyBundle k;
        if (st.serverKey != null && !st.serverKey.trim().isEmpty()) {
            k = KeyBundle.decode(st.serverKey);
        } else {
            k = HybridCrypto.generateKeyBundle();
        }
        if (!k.hasPrivate()) throw new IllegalArgumentException("服务端密钥必须是私钥文本（RRKEY1...）");
        st.serverKey = k.encodePrivate();
        return k;
    }

    public static Map<String, KeyBundle> parseAllowedClients(String text) throws IOException {
        Map<String, KeyBundle> map = new HashMap<>();
        if (text == null) return map;
        for (String line : text.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty()) continue;
            KeyBundle k;
            try {
                k = KeyBundle.decode(s);
            } catch (RuntimeException e) {
                throw new IOException("客户端公钥格式错误: " + s.substring(0, Math.min(24, s.length())) + "...");
            }
            if (k.hasPrivate()) throw new IOException("这里只能填写客户端公钥（RRPUB1 开头）");
            map.put(k.keyId(), k.publicOnly());
        }
        return map;
    }

    /** 启动站点：返回已运行的 ServerEngine（TCP + UDP 同端口）。 */
    public static ServerEngine start(StationStore.Station st) throws IOException {
        File dir = new File(st.dir);
        validateCustomSite(dir);
        boolean keyMode = ServerEngine.ACCESS_KEY.equals(st.access);
        ServerEngine.Options o = new ServerEngine.Options();
        o.siteDir = dir;
        o.port = st.port;
        o.access = keyMode ? ServerEngine.ACCESS_KEY : ServerEngine.ACCESS_OPEN;
        o.serverKeys = ensureServerKeys(st);
        o.allowedClients = parseAllowedClients(st.allowClients);
        o.udp = true;
        ServerEngine engine = new ServerEngine(o);
        engine.start();
        return engine;
    }

    public static String readResource(String path) throws IOException {
        try (InputStream in = StationManager.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("缺少内置资源: " + path);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public static void writeString(File f, String s) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(s);
        }
    }

    public static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
