package com.rawreader.desktop;

import com.rawreader.core.client.RrpClient;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.store.CredentialStore;
import com.rawreader.core.store.StationStore;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 桌面端运行时上下文：数据目录、凭据/站点存储、运行中的站点引擎、复用的 RRP 客户端。 */
public final class AppContext {
    public final File dataDir;
    public final CredentialStore credentials;
    public final StationStore stations;
    public final Map<String, ServerEngine> running = new ConcurrentHashMap<>();
    private final Map<String, RrpClient> clients = new ConcurrentHashMap<>();
    public org.cef.CefApp cefApp;
    /** 触发 CEF 初始化的占位客户端（jcefmaven build() 后第一次 createClient 才真正初始化 CEF）。 */
    public org.cef.CefClient warmClient;

    public AppContext() {
        this(defaultDataDir());
    }

    public AppContext(File dataDir) {
        this.dataDir = dataDir;
        if (!dataDir.exists()) dataDir.mkdirs();
        this.credentials = new CredentialStore(new File(dataDir, "credentials.properties"));
        this.stations = new StationStore(new File(dataDir, "stations.properties"));
    }

    public static File defaultDataDir() {
        String appData = System.getenv("APPDATA");
        File base = (appData != null && !appData.isEmpty())
                ? new File(appData)
                : new File(System.getProperty("user.home"), ".rawreader");
        return new File(base, "RawReader");
    }

    /** 按地址取（或建立）一个 RRP 客户端；凭据字典里找到对应站点就带上私钥与钉住的服务端公钥。 */
    public RrpClient clientFor(String scheme, String host, int port) throws Exception {
        CredentialStore.Credential cred = credentials.findForHost(host, port);
        String key = scheme + "|" + host + "|" + port + "|" + (cred == null ? "-"
                : cred.id + ":" + safeHash(cred.clientKey) + ":" + safeHash(cred.serverPub));
        RrpClient existing = clients.get(key);
        if (existing != null) return existing;

        RrpClient.Options o = new RrpClient.Options();
        o.scheme = scheme;
        o.host = host;
        o.port = port;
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
        RrpClient raced = clients.putIfAbsent(key, c);
        if (raced != null) {
            c.close();
            return raced;
        }
        return c;
    }

    private static int safeHash(String s) {
        return s == null ? 0 : s.trim().hashCode();
    }

    /** 凭据变更后，丢掉已建立的连接，下次导航按新凭据重连。 */
    public void dropClients() {
        for (RrpClient c : clients.values()) {
            try {
                c.close();
            } catch (Exception ignored) {
            }
        }
        clients.clear();
    }

    private boolean shutdownDone;

    /** 幂等：退出流程与 JVM 关闭钩子可能并发调用；每步各自兜底，单步异常不影响其它步骤。 */
    public synchronized void shutdown() {
        if (shutdownDone) return;
        shutdownDone = true;
        if (warmClient != null) {
            try {
                warmClient.dispose();
            } catch (Throwable ignored) {
            }
            warmClient = null;
        }
        try {
            dropClients();
        } catch (Throwable ignored) {
        }
        for (ServerEngine e : running.values()) {
            try {
                e.close();
            } catch (Throwable ignored) {
            }
        }
        running.clear();
    }
}
