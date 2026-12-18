package com.rawreader.core.server;

import com.rawreader.core.crypto.AuthEnvelope;
import com.rawreader.core.crypto.HybridCrypto;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.crypto.SessionCipher;
import com.rawreader.core.protocol.Frame;
import com.rawreader.core.transport.Connection;
import com.rawreader.core.transport.ConnectionHandler;
import com.rawreader.core.transport.TcpServer;
import com.rawreader.core.transport.UdpServer;
import com.rawreader.core.util.Hkdf;
import com.rawreader.core.util.Mime;
import com.rawreader.core.util.Wire;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;

/**
 * RRP 服务端引擎：同一端口同时监听 TCP 与 UDP。
 * 握手：HELLO → CHALLENGE → AUTH（双层签名信封）→ AUTH_OK，之后所有帧 AES-256-GCM 加密。
 */
public final class ServerEngine implements Closeable {
    public static final int DEFAULT_PORT = 9527;
    public static final String ACCESS_OPEN = "open";
    public static final String ACCESS_KEY = "key";
    public static final int DATA_CHUNK = 32 * 1024;

    public static final class Options {
        public File siteDir;
        public int port = DEFAULT_PORT;
        public String bindHost = "0.0.0.0";
        public String access = ACCESS_OPEN;
        public KeyBundle serverKeys;
        public Map<String, KeyBundle> allowedClients = new HashMap<>();
        public boolean udp = true;
    }

    private final Options opts;
    private TcpServer tcp;
    private UdpServer udp;
    private int boundPort;
    private volatile boolean running;

    public ServerEngine(Options opts) {
        this.opts = opts;
    }

    public synchronized void start() throws IOException {
        if (running) throw new IOException("站点已启动");
        if (!ACCESS_OPEN.equals(opts.access) && !ACCESS_KEY.equals(opts.access)) throw new IOException("访问模式无效");
        if (opts.siteDir == null || !opts.siteDir.isDirectory()) {
            throw new IOException("站点目录不存在: " + opts.siteDir);
        }
        if (opts.serverKeys == null || !opts.serverKeys.hasPrivate()) {
            opts.serverKeys = HybridCrypto.generateKeyBundle();
        }
        if (ACCESS_KEY.equals(opts.access) && (opts.allowedClients == null || opts.allowedClients.isEmpty())) {
            throw new IOException("私钥访问模式至少需要配置一个客户端公钥");
        }
        ConnectionHandler handler = this::handleSession;
        tcp = new TcpServer(opts.bindHost, opts.port, handler);
        try {
            tcp.start();
            boundPort = tcp.getPort();
            if (opts.udp) {
                udp = new UdpServer(opts.bindHost, boundPort, handler);
                udp.start();
            }
            running = true;
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
    }

    public int getPort() {
        return boundPort;
    }

    public boolean isRunning() {
        return running;
    }

    public KeyBundle getServerKeys() {
        return opts.serverKeys;
    }

    public String getAccess() {
        return opts.access;
    }

    @Override
    public synchronized void close() {
        running = false;
        if (tcp != null) tcp.close();
        if (udp != null) udp.close();
    }

    private static final class UploadState {
        int streamId;
        File tmp;
        File target;
        FileOutputStream out;
        MessageDigest digest;
        long expectedSize;
        long received;
        int nextSeq;
        byte[] expectedDigest;
    }

    private void handleSession(Connection conn) {
        byte[] expectedChallenge = null;
        int challengeSessionId = 0;
        SessionCipher cipher = null;
        UploadState up = null;
        try {
            while (true) {
                Frame in = conn.read();
                if (in == null) break;
                if (cipher == null) {
                    if (in.type == Frame.FrameType.HELLO) {
                        byte[] challenge = AuthEnvelope.randomChallenge();
                        challengeSessionId = new SecureRandom().nextInt();
                        if (challengeSessionId == 0) challengeSessionId = 1;
                        expectedChallenge = challenge;
                        conn.send(new Frame(Frame.FrameType.CHALLENGE, 0, 0,
                                AuthEnvelope.buildChallenge(challengeSessionId, challenge, opts.serverKeys)));
                    } else if (in.type == Frame.FrameType.AUTH) {
                        if (expectedChallenge == null) {
                            conn.send(AuthEnvelope.errFrame(0, "no-challenge"));
                            break;
                        }
                        try {
                            boolean requireKey = ACCESS_KEY.equals(opts.access);
                            AuthEnvelope.ServerAuth sa = AuthEnvelope.verifyAuth(
                                    in.payload, requireKey, opts.serverKeys, opts.allowedClients, expectedChallenge);
                            expectedChallenge = null;
                            cipher = SessionCipher.forServer(sa.sessionKey);
                            conn.send(new Frame(Frame.FrameType.AUTH_OK, 0, 0, Wire.i32(challengeSessionId)));
                        } catch (RuntimeException e) {
                            conn.send(AuthEnvelope.errFrame(0, "auth failed"));
                            break;
                        }
                    } else if (in.type == Frame.FrameType.ERR) {
                        break;
                    } else {
                        conn.send(AuthEnvelope.errFrame(0, "protocol error"));
                        break;
                    }
                    continue;
                }

                Frame f;
                try {
                    f = cipher.open(in);
                } catch (RuntimeException e) {
                    break; // 认证失败的密文帧，直接断开
                }

                switch (f.type) {
                    case Frame.FrameType.PING:
                        sendEnc(conn, cipher, new Frame(Frame.FrameType.PONG, f.streamId, 0, new byte[0]));
                        break;
                    case Frame.FrameType.REQ:
                        handleRequest(conn, cipher, f);
                        break;
                    case Frame.FrameType.FILE_BEGIN:
                        up = beginUpload(conn, cipher, f, up);
                        break;
                    case Frame.FrameType.FILE_CHUNK:
                        chunkUpload(conn, cipher, f, up);
                        break;
                    case Frame.FrameType.FILE_END:
                        endUpload(conn, cipher, f, up);
                        if (up != null && up.streamId == f.streamId) up = null;
                        break;
                    default:
                        sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                                "unsupported frame".getBytes(StandardCharsets.UTF_8)));
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (up != null) cleanupUpload(up, true);
            conn.close();
        }
    }

    private static void sendEnc(Connection conn, SessionCipher cipher, Frame plain) throws IOException {
        conn.send(cipher.seal(plain));
    }

    private static byte[] metaPayload(int status, String mime, long length, byte[] sha) {
        return Wire.join(Wire.i32(status), Wire.str(mime), Wire.i64(length), Wire.blobU16(sha));
    }

    private static void sendSimpleResponse(Connection conn, SessionCipher cipher, int streamId,
                                           int status, String mime, byte[] body) throws IOException {
        sendEnc(conn, cipher, new Frame(Frame.FrameType.META, streamId, 0, metaPayload(status, mime, body.length, new byte[0])));
        if (body.length > 0) sendEnc(conn, cipher, new Frame(Frame.FrameType.DATA, streamId, 0, body));
        sendEnc(conn, cipher, new Frame(Frame.FrameType.END, streamId, 0, new byte[0]));
    }

    private static byte[] errorPage(int status, String text) {
        String html = "<!doctype html><html><head><meta charset=\"utf-8\"><title>" + status + "</title></head>"
                + "<body style=\"font-family:system-ui,sans-serif;padding:40px;color:#333\"><h1>" + status + "</h1><p>"
                + text + "</p></body></html>";
        return html.getBytes(StandardCharsets.UTF_8);
    }

    private void handleRequest(Connection conn, SessionCipher cipher, Frame f) throws IOException {
        Wire.Reader r = new Wire.Reader(f.payload);
        String method = r.str();
        String path = r.str();
        if (!"GET".equals(method)) {
            sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                    "unsupported method".getBytes(StandardCharsets.UTF_8)));
            return;
        }
        File base = opts.siteDir.getCanonicalFile();
        String rel = path == null ? "" : path.replace('\\', '/');
        int q = rel.indexOf('?');
        if (q >= 0) rel = rel.substring(0, q);
        int h = rel.indexOf('#');
        if (h >= 0) rel = rel.substring(0, h);
        if (rel.isEmpty() || rel.equals("/")) rel = "/main.html";
        while (rel.startsWith("/")) rel = rel.substring(1);

        File target = new File(base, rel).getCanonicalFile();
        if (target.isDirectory()) target = new File(target, "index.html").getCanonicalFile();
        if (!target.toPath().startsWith(base.toPath()) || target.getName().startsWith(".rr-upload-")
                || (target.exists() && !target.toPath().toRealPath().startsWith(base.toPath().toRealPath()))) {
            sendSimpleResponse(conn, cipher, f.streamId, 403, "text/html; charset=utf-8", errorPage(403, "禁止访问"));
            return;
        }
        if (!target.isFile()) {
            sendSimpleResponse(conn, cipher, f.streamId, 404, "text/html; charset=utf-8", errorPage(404, "页面不存在"));
            return;
        }

        String mime = Mime.of(target.getName());
        long size = target.length();
        sendEnc(conn, cipher, new Frame(Frame.FrameType.META, f.streamId, 0, metaPayload(200, mime, size, new byte[0])));
        try (FileInputStream in = new FileInputStream(target)) {
            byte[] buf = new byte[DATA_CHUNK];
            int seq = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                byte[] chunk = new byte[n];
                System.arraycopy(buf, 0, chunk, 0, n);
                sendEnc(conn, cipher, new Frame(Frame.FrameType.DATA, f.streamId, seq++, chunk));
            }
        }
        sendEnc(conn, cipher, new Frame(Frame.FrameType.END, f.streamId, 0, new byte[0]));
    }

    private static File uploadTarget(File siteDir, String remotePath) throws IOException {
        String rel = remotePath == null ? "" : remotePath.replace('\\', '/');
        while (rel.startsWith("/")) rel = rel.substring(1);
        if (rel.startsWith("uploads/")) rel = rel.substring(8);
        if (rel.isEmpty()) throw new IOException("empty upload path");

        File root = siteDir.toPath().toRealPath().toFile();
        File uploads = new File(root, "uploads");
        if (uploads.exists() && !uploads.isDirectory()) throw new IOException("uploads is not a directory");
        if (!uploads.exists() && !uploads.mkdirs()) throw new IOException("mkdir failed");
        File realUploads = uploads.toPath().toRealPath().toFile();
        if (!realUploads.toPath().startsWith(root.toPath())) throw new IOException("invalid upload directory");

        String[] parts = rel.split("/", -1);
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.contains(":")
                    || part.endsWith(".") || part.endsWith(" ") || part.startsWith(".rr-upload-")) {
                throw new IOException("invalid upload path");
            }
        }
        File target = new File(realUploads, rel);
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("mkdir failed");
        if (parent == null || !parent.toPath().toRealPath().startsWith(realUploads.toPath())) {
            throw new IOException("invalid upload directory");
        }
        if (target.exists() && !target.toPath().toRealPath().startsWith(realUploads.toPath())) {
            throw new IOException("invalid upload target");
        }
        return target;
    }

    private UploadState beginUpload(Connection conn, SessionCipher cipher, Frame f, UploadState prev) throws IOException {
        if (prev != null) cleanupUpload(prev, true);
        UploadState up = new UploadState();
        try {
            Wire.Reader r = new Wire.Reader(f.payload);
            String remotePath = r.str();
            long size = r.i64();
            byte[] sha = r.blobU16();
            if (size < 0 || sha.length != 32) throw new IOException("invalid upload metadata");
            File target = uploadTarget(opts.siteDir, remotePath);
            File parent = target.getParentFile();
            up.streamId = f.streamId;
            up.target = target;
            up.tmp = File.createTempFile(".rr-upload-", ".part", parent);
            up.out = new FileOutputStream(up.tmp);
            up.digest = MessageDigest.getInstance("SHA-256");
            up.expectedSize = size;
            up.expectedDigest = sha;
            up.received = 0;
            sendEnc(conn, cipher, new Frame(Frame.FrameType.FILE_ACK, f.streamId, 0, new byte[0]));
            return up;
        } catch (Exception e) {
            cleanupUpload(up, true);
            sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                    "upload begin failed".getBytes(StandardCharsets.UTF_8)));
            return null;
        }
    }

    private void chunkUpload(Connection conn, SessionCipher cipher, Frame f, UploadState up) throws IOException {
        if (up == null || f.streamId != up.streamId) {
            sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                    "no active upload".getBytes(StandardCharsets.UTF_8)));
            return;
        }
        if (f.seq != up.nextSeq || f.payload.length > up.expectedSize - up.received) {
            cleanupUpload(up, true);
            sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                    "invalid upload chunk".getBytes(StandardCharsets.UTF_8)));
            throw new IOException("invalid upload chunk");
        }
        up.out.write(f.payload);
        up.digest.update(f.payload);
        up.received += f.payload.length;
        up.nextSeq++;
        sendEnc(conn, cipher, new Frame(Frame.FrameType.FILE_ACK, f.streamId, f.seq + 1, new byte[0]));
    }

    private void endUpload(Connection conn, SessionCipher cipher, Frame f, UploadState up) throws IOException {
        if (up == null || f.streamId != up.streamId) {
            sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                    "no active upload".getBytes(StandardCharsets.UTF_8)));
            return;
        }
        up.out.close();
        byte[] digest = up.digest.digest();
        boolean ok = f.seq == up.nextSeq && up.received == up.expectedSize
                && Hkdf.constantTimeEquals(digest, up.expectedDigest);
        if (!ok) {
            cleanupUpload(up, true);
            sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                    "upload verify failed".getBytes(StandardCharsets.UTF_8)));
            return;
        }
        try {
            Files.move(up.tmp.toPath(), up.target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            cleanupUpload(up, true);
            sendEnc(conn, cipher, new Frame(Frame.FrameType.ERR, f.streamId, 0,
                    "upload save failed".getBytes(StandardCharsets.UTF_8)));
            return;
        }
        sendEnc(conn, cipher, new Frame(Frame.FrameType.FILE_ACK, f.streamId, f.seq + 1, new byte[0]));
    }

    private static void cleanupUpload(UploadState up, boolean deleteTmp) {
        try {
            if (up.out != null) up.out.close();
        } catch (IOException ignored) {
        }
        if (deleteTmp && up.tmp != null) {
            // noinspection ResultOfMethodCallIgnored
            up.tmp.delete();
        }
    }
}
