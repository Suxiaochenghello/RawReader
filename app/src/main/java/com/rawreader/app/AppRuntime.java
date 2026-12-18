package com.rawreader.app;

import android.content.Context;

import com.rawreader.core.client.RrpClient;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.station.StationManager;
import com.rawreader.core.store.CredentialStore;
import com.rawreader.core.store.StationStore;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Android 进程级运行时：数据目录、凭据/站点存储、运行中的站点引擎、复用的 RRP 客户端。 */
public final class AppRuntime {
    private static AppRuntime instance;

    public final Context app;
    public final File dataDir;
    public final CredentialStore credentials;
    public final StationStore stations;
    public final Map<String, ServerEngine> running = new ConcurrentHashMap<>();
    private final Map<String, RrpClient> clients = new ConcurrentHashMap<>();

    public static synchronized AppRuntime get(Context c) {
        if (instance == null) instance = new AppRuntime(c.getApplicationContext());
        return instance;
    }

    private AppRuntime(Context app) {
        this.app = app;
        this.dataDir = app.getFilesDir();
        if (!dataDir.exists()) dataDir.mkdirs();
        this.credentials = new CredentialStore(new File(dataDir, "credentials.properties"));
        this.stations = new StationStore(new File(dataDir, "stations.properties"));
    }

    public synchronized RrpClient clientFor(String scheme, String host, int port) throws Exception {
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
        clients.put(key, c);
        return c;
    }

    private static int safeHash(String s) {
        return s == null ? 0 : s.trim().hashCode();
    }

    public synchronized void dropClients() {
        for (RrpClient c : clients.values()) {
            try {
                c.close();
            } catch (Exception ignored) {
            }
        }
        clients.clear();
    }

    public synchronized ServerEngine startStation(StationStore.Station st) throws IOException {
        ServerEngine e = StationManager.start(st);
        stations.upsert(st);
        try {
            stations.save();
        } catch (IOException ignored) {
        }
        running.put(st.id, e);
        return e;
    }

    public synchronized void stopStation(String id) {
        ServerEngine e = running.remove(id);
        if (e != null) e.close();
    }

    public synchronized void stopAll() {
        for (ServerEngine e : running.values()) {
            try {
                e.close();
            } catch (Exception ignored) {
            }
        }
        running.clear();
    }
}
