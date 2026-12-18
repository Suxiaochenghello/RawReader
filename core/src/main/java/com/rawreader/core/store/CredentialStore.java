package com.rawreader.core.store;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;

/** 客户端“站点访问凭据”字典的持久化：站点 → 客户端私钥 + 服务端公钥。 */
public final class CredentialStore {
    public static final class Credential {
        public String id = "";
        public String name = "";
        public String url = "";
        public String clientKey = "";
        public String serverPub = "";

        public Credential copy() {
            Credential c = new Credential();
            c.id = id;
            c.name = name;
            c.url = url;
            c.clientKey = clientKey;
            c.serverPub = serverPub;
            return c;
        }
    }

    private final File file;
    private final LinkedHashMap<String, Credential> items = new LinkedHashMap<>();

    public CredentialStore(File file) {
        this.file = file;
        load();
    }

    public synchronized void load() {
        items.clear();
        if (file == null || !file.isFile()) return;
        Properties p = new Properties();
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            return;
        }
        TreeSet<String> ids = new TreeSet<>();
        for (String k : p.stringPropertyNames()) {
            if (k.startsWith("cred.") && k.endsWith(".id")) {
                String id = k.substring(5, k.length() - 3);
                ids.add(id);
            }
        }
        for (String id : ids) {
            Credential c = new Credential();
            c.id = id;
            c.name = p.getProperty("cred." + id + ".name", "");
            c.url = p.getProperty("cred." + id + ".url", "");
            c.clientKey = p.getProperty("cred." + id + ".clientKey", "");
            c.serverPub = p.getProperty("cred." + id + ".serverPub", "");
            items.put(id, c);
        }
    }

    public synchronized void save() throws IOException {
        Properties p = new Properties();
        for (Map.Entry<String, Credential> e : items.entrySet()) {
            Credential c = e.getValue();
            String pre = "cred." + e.getKey() + ".";
            p.setProperty(pre + "id", e.getKey());
            p.setProperty(pre + "name", c.name == null ? "" : c.name);
            p.setProperty(pre + "url", c.url == null ? "" : c.url);
            p.setProperty(pre + "clientKey", c.clientKey == null ? "" : c.clientKey);
            p.setProperty(pre + "serverPub", c.serverPub == null ? "" : c.serverPub);
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            p.store(w, "RawReader site credentials");
        }
    }

    public synchronized List<Credential> list() {
        List<Credential> out = new ArrayList<>();
        for (Credential c : items.values()) out.add(c.copy());
        return out;
    }

    public synchronized void upsert(Credential c) {
        if (c.id == null || c.id.isEmpty()) {
            String id = "c" + Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36);
            c.id = id;
        }
        items.put(c.id, c.copy());
    }

    public synchronized void remove(String id) {
        items.remove(id);
    }

    /** 按 host + port 查找，地址里 scheme 不同也视为匹配。 */
    public synchronized Credential findForHost(String host, int port) {
        for (Credential c : items.values()) {
            String u = c.url == null ? "" : c.url.trim();
            if (u.isEmpty()) continue;
            try {
                String rest = u;
                int i = rest.indexOf("://");
                if (i >= 0) rest = rest.substring(i + 3);
                int slash = rest.indexOf('/');
                if (slash >= 0) rest = rest.substring(0, slash);
                String h;
                int p = 9527;
                if (rest.startsWith("[")) {
                    int cl = rest.indexOf(']');
                    if (cl < 0) continue;
                    h = rest.substring(1, cl);
                    if (cl + 1 < rest.length() && rest.charAt(cl + 1) == ':') p = Integer.parseInt(rest.substring(cl + 2));
                } else {
                    int colon = rest.lastIndexOf(':');
                    if (colon >= 0) {
                        h = rest.substring(0, colon);
                        p = Integer.parseInt(rest.substring(colon + 1));
                    } else {
                        h = rest;
                    }
                }
                if (h.equalsIgnoreCase(host) && p == port) return c.copy();
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }
}
