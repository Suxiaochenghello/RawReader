package com.rawreader.desktop;

import com.rawreader.core.client.RrpClient;
import com.rawreader.core.client.RrpUrl;
import com.rawreader.core.crypto.HybridCrypto;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.station.StationManager;
import com.rawreader.core.store.CredentialStore;
import com.rawreader.core.store.StationStore;
import com.rawreader.core.util.RrpException;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Java side of the desktop bridge used by the native C# shell.
 * <p>
 * Wire protocol: UTF-8 lines, fields separated by TAB, free-form arguments/results are Base64(UTF-8).
 * <ul>
 *   <li>{@code GET <b64(url)>} → {@code status <b64(mime)> <b64(body)>}</li>
 *   <li>other commands → {@code OK[<b64(field)>...]} / {@code ERR<b64(message)>}; list commands
 *       reply {@code OK<n>} followed by {@code n} field lines.</li>
 *   <li>UPLOAD / DOWNLOAD may emit {@code PROGRESS<done><total>} lines before the terminal reply.</li>
 * </ul>
 */
public final class BridgeMain {
    private static final java.nio.charset.Charset UTF8 = StandardCharsets.UTF_8;
    private static final Base64.Encoder ENC = Base64.getEncoder();
    private static final Base64.Decoder DEC = Base64.getDecoder();

    public static void main(String[] args) throws Exception {
        final Bridge bridge = new Bridge();
        Runtime.getRuntime().addShutdownHook(new Thread(bridge::closeAll, "rr-bridge-shutdown"));

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, UTF8));
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(System.out, UTF8));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.trim().isEmpty()) continue;
            String[] parts = line.split("\t", -1);
            String cmd = parts[0];
            try {
                if ("GET".equals(cmd)) {
                    RrpUrl url = RrpUrl.parse(arg(parts, 1));
                    RrpClient.Response resp = bridge.get(url);
                    out.write(resp.status + "\t"
                            + b64(resp.mime == null ? "application/octet-stream" : resp.mime) + "\t"
                            + b64(resp.body == null ? new byte[0] : resp.body));
                    out.write('\n');
                    out.flush();
                    continue;
                }
                handle(bridge, cmd, parts, out);
                out.flush();
            } catch (Throwable e) {
                if ("GET".equals(cmd)) {
                    out.write("502\t" + b64("text/plain; charset=utf-8") + "\t" + b64("RRP bridge error: " + message(e)));
                    out.write('\n');
                } else {
                    out.write("ERR\t" + b64(message(e)) + "\n");
                }
                out.flush();
            }
        }
        bridge.closeAll();
    }

    private static void handle(Bridge bridge, String cmd, String[] p, BufferedWriter out) throws Exception {
        switch (cmd) {
            case "PING":
                writeOk(out);
                break;
            case "DATA_DIR":
                writeOk(out, bridge.dataDir.getAbsolutePath());
                break;
            case "STATIONS":
                writeRows(out, bridge.listStations());
                break;
            case "STATION_VALIDATE":
                StationManager.validateCustomSite(new File(arg(p, 1)));
                writeOk(out);
                break;
            case "STATION_QUICK":
                writeOk(out, bridge.createQuick(arg(p, 1), Integer.parseInt(arg(p, 2)), arg(p, 3)));
                break;
            case "STATION_ADD":
                writeOk(out, bridge.addCustom(arg(p, 1), new File(arg(p, 2)), Integer.parseInt(arg(p, 3)), arg(p, 4)));
                break;
            case "STATION_SAVE":
                writeOk(out, bridge.saveStation(arg(p, 1), arg(p, 2), Integer.parseInt(arg(p, 3)), arg(p, 4), arg(p, 5)));
                break;
            case "STATION_START":
                bridge.startStation(arg(p, 1));
                writeOk(out);
                break;
            case "STATION_STOP":
                bridge.stopStation(arg(p, 1));
                writeOk(out);
                break;
            case "STATION_DELETE":
                bridge.deleteStation(arg(p, 1));
                writeOk(out);
                break;
            case "STATION_PUB":
                writeOk(out, bridge.stationPub(arg(p, 1)));
                break;
            case "CREDS":
                writeRows(out, bridge.listCreds());
                break;
            case "CRED_SAVE":
                writeOk(out, bridge.saveCred(arg(p, 1), arg(p, 2), arg(p, 3), arg(p, 4), arg(p, 5)));
                break;
            case "CRED_DELETE":
                bridge.deleteCred(arg(p, 1));
                writeOk(out);
                break;
            case "CRED_GENKEY": {
                KeyBundle k = HybridCrypto.generateKeyBundle();
                out.write("OK\t" + b64(k.encodePrivate()) + "\t" + b64(k.encodePublic()) + "\n");
                break;
            }
            case "UPLOAD":
                bridge.upload(arg(p, 1), arg(p, 2), arg(p, 3), out);
                writeOk(out);
                break;
            case "DOWNLOAD":
                bridge.download(arg(p, 1), arg(p, 2), arg(p, 3), out);
                writeOk(out);
                break;
            default:
                throw new IllegalArgumentException("未知命令: " + cmd);
        }
    }

    // ---------------- protocol helpers ----------------

    private static String arg(String[] parts, int idx) {
        if (idx >= parts.length) throw new IllegalArgumentException("命令缺少参数");
        return new String(DEC.decode(parts[idx]), UTF8);
    }

    private static String b64(String value) {
        return ENC.encodeToString(value.getBytes(UTF8));
    }

    private static String b64(byte[] value) {
        return ENC.encodeToString(value);
    }

    private static void writeOk(BufferedWriter out) throws IOException {
        out.write("OK\n");
    }

    private static void writeOk(BufferedWriter out, String payload) throws IOException {
        out.write("OK\t" + b64(payload == null ? "" : payload) + "\n");
    }

    private static void writeRows(BufferedWriter out, List<String[]> rows) throws IOException {
        out.write("OK\t" + rows.size() + "\n");
        for (String[] row : rows) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < row.length; i++) {
                if (i > 0) sb.append('\t');
                sb.append(b64(row[i] == null ? "" : row[i]));
            }
            out.write(sb.toString());
            out.write('\n');
        }
    }

    private static void emitProgress(BufferedWriter out, long done, long total) {
        try {
            out.write("PROGRESS\t" + done + "\t" + total + "\n");
            out.flush();
        } catch (IOException ignored) {
        }
    }

    private static String message(Throwable e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) m = e.getClass().getSimpleName();
        return m.replace('\r', ' ').replace('\n', ' ');
    }

    // ---------------- bridge state ----------------

    @FunctionalInterface
    private interface ClientOp<T> {
        T run(RrpClient client) throws Exception;
    }

    private static final class Bridge {
        final File dataDir;
        final CredentialStore credentials;
        final StationStore stations;
        final Map<String, ServerEngine> running = new ConcurrentHashMap<>();
        final Map<String, RrpClient> clients = new HashMap<>();

        Bridge() {
            this.dataDir = defaultDataDir();
            if (!dataDir.exists()) dataDir.mkdirs();
            this.credentials = new CredentialStore(new File(dataDir, "credentials.properties"));
            this.stations = new StationStore(new File(dataDir, "stations.properties"));
        }

        private static File defaultDataDir() {
            String appData = System.getenv("APPDATA");
            File base = (appData != null && !appData.isEmpty())
                    ? new File(appData)
                    : new File(System.getProperty("user.home"), ".rawreader");
            return new File(base, "RawReader");
        }

        private static String normalizeAccess(String access) {
            return "key".equalsIgnoreCase(access == null ? "" : access.trim()) ? "key" : "open";
        }

        private static void checkPort(int port) {
            if (port < 1 || port > 65535) throw new IllegalArgumentException("端口无效，请输入 1-65535 的数字。");
        }

        // ---- stations ----

        List<String[]> listStations() {
            List<String[]> rows = new ArrayList<>();
            for (StationStore.Station s : stations.list()) {
                String pub = "";
                try {
                    if (s.serverKey != null && !s.serverKey.trim().isEmpty()) {
                        pub = KeyBundle.decode(s.serverKey).encodePublic();
                    }
                } catch (RuntimeException ignored) {
                }
                rows.add(new String[]{
                        s.id, s.name, s.dir, String.valueOf(s.port), s.access,
                        s.allowClients == null ? "" : s.allowClients, pub,
                        running.containsKey(s.id) ? "1" : "0", stationUrl(s.port)
                });
            }
            return rows;
        }

        private static String stationUrl(int port) {
            String ip = firstLanIpv4();
            return ip == null ? "" : "rr://" + ip + ":" + port + "/";
        }

        private static String firstLanIpv4() {
            try {
                for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                    for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                        if (!(a instanceof Inet4Address)) continue;
                        String ip = a.getHostAddress();
                        if (ip.startsWith("169.254.")) continue;
                        return ip;
                    }
                }
            } catch (Exception ignored) {
            }
            return null;
        }

        String createQuick(String name, int port, String access) throws IOException {
            checkPort(port);
            String nm = (name == null || name.trim().isEmpty()) ? "我的站点" : name.trim();
            File dir = StationManager.newQuickSiteDir(new File(dataDir, "sites"), nm);
            StationManager.writeQuickTemplate(dir, nm);
            StationStore.Station st = new StationStore.Station();
            st.name = nm;
            st.dir = dir.getAbsolutePath();
            st.port = port;
            st.access = normalizeAccess(access);
            stations.upsert(st);
            stations.save();
            return st.id;
        }

        String addCustom(String name, File dir, int port, String access) throws IOException {
            checkPort(port);
            StationManager.validateCustomSite(dir);
            String nm = (name == null || name.trim().isEmpty()) ? dir.getName() : name.trim();
            StationStore.Station st = new StationStore.Station();
            st.name = nm;
            st.dir = dir.getAbsolutePath();
            st.port = port;
            st.access = normalizeAccess(access);
            stations.upsert(st);
            stations.save();
            return st.id;
        }

        String saveStation(String id, String name, int port, String access, String allowText) throws IOException {
            checkPort(port);
            String ac = normalizeAccess(access);
            Map<String, KeyBundle> allowed = StationManager.parseAllowedClients(allowText == null ? "" : allowText);
            if ("key".equals(ac) && allowed.isEmpty()) {
                throw new IllegalArgumentException("需要私钥访问时，至少要填一个允许的客户端公钥（RRPUB1…）");
            }
            StationStore.Station st = stations.get(id);
            if (st == null) throw new IllegalArgumentException("站点不存在");
            boolean wasRunning = running.containsKey(id);
            if (wasRunning) {
                ServerEngine e = running.remove(id);
                if (e != null) e.close();
                dropClients();
            }
            st.name = name == null ? "" : name.trim();
            st.port = port;
            st.access = ac;
            st.allowClients = allowText == null ? "" : allowText;
            stations.upsert(st);
            stations.save();
            return wasRunning ? "1" : "0";
        }

        void startStation(String id) throws IOException {
            StationStore.Station st = stations.get(id);
            if (st == null) throw new IllegalArgumentException("站点不存在");
            if (running.containsKey(id)) throw new IllegalStateException("该站点已经在运行中。");
            ServerEngine engine = StationManager.start(st);
            try {
                stations.upsert(st);
                stations.save();
            } catch (IOException e) {
                engine.close();
                throw e;
            }
            running.put(id, engine);
        }

        void stopStation(String id) {
            ServerEngine engine = running.remove(id);
            if (engine != null) {
                engine.close();
                dropClients();
            }
        }

        void deleteStation(String id) throws IOException {
            stopStation(id);
            stations.remove(id);
            stations.save();
        }

        String stationPub(String id) throws IOException {
            StationStore.Station st = stations.get(id);
            if (st == null) throw new IllegalArgumentException("站点不存在");
            KeyBundle k = StationManager.ensureServerKeys(st);
            stations.upsert(st);
            stations.save();
            return k.encodePublic();
        }

        // ---- credentials ----

        List<String[]> listCreds() {
            List<String[]> rows = new ArrayList<>();
            for (CredentialStore.Credential c : credentials.list()) {
                rows.add(new String[]{
                        c.id, c.name == null ? "" : c.name, c.url == null ? "" : c.url,
                        c.clientKey == null ? "" : c.clientKey, c.serverPub == null ? "" : c.serverPub,
                        publicFromPrivate(c.clientKey)
                });
            }
            return rows;
        }

        private static String publicFromPrivate(String keyText) {
            try {
                if (keyText == null || !KeyBundle.isKeyText(keyText)) return "";
                KeyBundle k = KeyBundle.decode(keyText);
                if (!k.hasPrivate()) return "";
                return k.encodePublic();
            } catch (RuntimeException e) {
                return "";
            }
        }

        String saveCred(String id, String name, String url, String clientKey, String serverPub) throws IOException {
            String u = url == null ? "" : url.trim();
            if (u.isEmpty()) throw new IllegalArgumentException("请填写站点地址，例如 rr://192.168.1.10:9527/");
            try {
                RrpUrl.parse(u);
            } catch (RrpException e) {
                throw new IllegalArgumentException("站点地址格式不正确：" + message(e));
            }
            String ck = clientKey == null ? "" : clientKey.trim();
            if (!ck.isEmpty()) {
                KeyBundle k;
                try {
                    k = KeyBundle.decode(ck);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException("客户端私钥格式错误：" + message(e));
                }
                if (!k.hasPrivate()) {
                    throw new IllegalArgumentException("“客户端私钥”这里必须填 RRKEY1 开头的私钥文本（RRPUB1 是公钥，不能当私钥用）。");
                }
            }
            String sp = serverPub == null ? "" : serverPub.trim();
            if (!sp.isEmpty()) {
                try {
                    KeyBundle.decode(sp);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException("服务端公钥格式错误：" + message(e));
                }
            }
            CredentialStore.Credential c = new CredentialStore.Credential();
            c.id = id == null ? "" : id;
            c.name = (name == null || name.trim().isEmpty()) ? u : name.trim();
            c.url = u;
            c.clientKey = ck;
            c.serverPub = sp;
            credentials.upsert(c);
            credentials.save();
            dropClients();
            return c.id;
        }

        void deleteCred(String id) throws IOException {
            credentials.remove(id);
            credentials.save();
            dropClients();
        }

        // ---- RRP client pool / get / transfer ----

        private RrpClient clientFor(RrpUrl u, CredentialStore.Credential cred, String key) throws Exception {
            RrpClient existing = clients.get(key);
            if (existing != null) return existing;
            RrpClient.Options o = new RrpClient.Options();
            o.scheme = u.scheme;
            o.host = u.host;
            o.port = u.port;
            o.timeoutMs = 12000;
            if (cred != null) {
                try {
                    if (KeyBundle.isKeyText(cred.clientKey)) {
                        KeyBundle k = KeyBundle.decode(cred.clientKey);
                        if (k.hasPrivate()) o.clientKeys = k;
                    }
                } catch (RuntimeException ignored) {
                }
                try {
                    if (KeyBundle.isKeyText(cred.serverPub)) o.serverPub = KeyBundle.decode(cred.serverPub);
                } catch (RuntimeException ignored) {
                }
            }
            RrpClient c = new RrpClient(o);
            c.connect();
            clients.put(key, c);
            return c;
        }

        private static String cacheKey(RrpUrl u, CredentialStore.Credential cred) {
            String tail = cred == null ? "-" : cred.id + ":" + safeHash(cred.clientKey) + ":" + safeHash(cred.serverPub);
            return u.scheme + "|" + u.host + "|" + u.port + "|" + tail;
        }

        private static int safeHash(String s) {
            return s == null ? 0 : s.trim().hashCode();
        }

        private void closeClient(String key) {
            RrpClient c = clients.remove(key);
            if (c != null) {
                try {
                    c.close();
                } catch (Exception ignored) {
                }
            }
        }

        private <T> T withClient(RrpUrl u, ClientOp<T> op) throws Exception {
            CredentialStore.Credential cred = credentials.findForHost(u.host, u.port);
            String key = cacheKey(u, cred);
            boolean cached = clients.containsKey(key);
            try {
                return op.run(clientFor(u, cred, key));
            } catch (Exception e) {
                if (e instanceof IOException || e instanceof RrpException) {
                    closeClient(key);
                    if (cached) return op.run(clientFor(u, cred, key));
                }
                throw e;
            }
        }

        RrpClient.Response get(RrpUrl u) throws Exception {
            return withClient(u, client -> client.get(u.path));
        }

        void upload(String baseUrl, String localPath, String remotePath, BufferedWriter out) throws Exception {
            RrpUrl base = RrpUrl.parse(baseUrl);
            File src = new File(localPath);
            if (!src.isFile()) throw new IOException("上传文件不存在: " + src);
            String rp = remotePath == null ? "" : remotePath.trim();
            if (rp.isEmpty()) throw new IllegalArgumentException("远程路径不能为空");
            withClient(base, client -> {
                client.upload(src, rp, (done, total) -> emitProgress(out, done, total));
                return null;
            });
        }

        void download(String baseUrl, String remotePath, String localPath, BufferedWriter out) throws Exception {
            RrpUrl base = RrpUrl.parse(baseUrl);
            File dest = new File(localPath);
            String rp = remotePath == null ? "" : remotePath.trim();
            if (rp.isEmpty()) rp = "/";
            if (!rp.startsWith("/")) rp = "/" + rp;
            final String path = rp;
            withClient(base, client -> {
                client.download(path, dest, (done, total) -> emitProgress(out, done, total));
                return null;
            });
        }

        synchronized void closeAll() {
            for (RrpClient c : clients.values()) {
                try {
                    c.close();
                } catch (Exception ignored) {
                }
            }
            clients.clear();
            for (ServerEngine e : running.values()) {
                try {
                    e.close();
                } catch (Exception ignored) {
                }
            }
            running.clear();
        }

        void dropClients() {
            for (RrpClient c : clients.values()) {
                try {
                    c.close();
                } catch (Exception ignored) {
                }
            }
            clients.clear();
        }
    }
}
