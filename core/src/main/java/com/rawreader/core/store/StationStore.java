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
import java.util.Properties;
import java.util.TreeSet;

/** 客户端内“我的站点”列表（快速建站 / 自定义建站）的持久化。 */
public final class StationStore {
    public static final class Station {
        public String id = "";
        public String name = "";
        public String dir = "";
        public int port = 9527;
        public String access = "open"; // open | key
        public String serverKey = "";  // RRKEY1 私钥文本
        public String allowClients = ""; // 多行 RRPUB1 公钥

        public Station copy() {
            Station s = new Station();
            s.id = id;
            s.name = name;
            s.dir = dir;
            s.port = port;
            s.access = access;
            s.serverKey = serverKey;
            s.allowClients = allowClients;
            return s;
        }
    }

    private final File file;
    private final LinkedHashMap<String, Station> items = new LinkedHashMap<>();

    public StationStore(File file) {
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
            if (k.startsWith("st.") && k.endsWith(".id")) {
                ids.add(k.substring(3, k.length() - 3));
            }
        }
        for (String id : ids) {
            Station s = new Station();
            s.id = id;
            s.name = p.getProperty("st." + id + ".name", "");
            s.dir = p.getProperty("st." + id + ".dir", "");
            try {
                s.port = Integer.parseInt(p.getProperty("st." + id + ".port", "9527"));
            } catch (NumberFormatException e) {
                s.port = 9527;
            }
            s.access = p.getProperty("st." + id + ".access", "open");
            s.serverKey = p.getProperty("st." + id + ".serverKey", "");
            s.allowClients = p.getProperty("st." + id + ".allowClients", "");
            items.put(id, s);
        }
    }

    public synchronized void save() throws IOException {
        Properties p = new Properties();
        for (java.util.Map.Entry<String, Station> e : items.entrySet()) {
            Station s = e.getValue();
            String pre = "st." + e.getKey() + ".";
            p.setProperty(pre + "id", e.getKey());
            p.setProperty(pre + "name", s.name == null ? "" : s.name);
            p.setProperty(pre + "dir", s.dir == null ? "" : s.dir);
            p.setProperty(pre + "port", String.valueOf(s.port));
            p.setProperty(pre + "access", s.access == null ? "open" : s.access);
            p.setProperty(pre + "serverKey", s.serverKey == null ? "" : s.serverKey);
            p.setProperty(pre + "allowClients", s.allowClients == null ? "" : s.allowClients);
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            p.store(w, "RawReader stations");
        }
    }

    public synchronized List<Station> list() {
        List<Station> out = new ArrayList<>();
        for (Station s : items.values()) out.add(s.copy());
        return out;
    }

    public synchronized Station get(String id) {
        Station s = items.get(id);
        return s == null ? null : s.copy();
    }

    public synchronized void upsert(Station s) {
        if (s.id == null || s.id.isEmpty()) {
            s.id = "s" + Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36);
        }
        items.put(s.id, s.copy());
    }

    public synchronized void remove(String id) {
        items.remove(id);
    }
}
