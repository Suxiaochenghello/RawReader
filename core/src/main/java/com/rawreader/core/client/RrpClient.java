package com.rawreader.core.client;

import com.rawreader.core.crypto.AuthEnvelope;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.crypto.SessionCipher;
import com.rawreader.core.protocol.Frame;
import com.rawreader.core.transport.Connection;
import com.rawreader.core.transport.TcpConnection;
import com.rawreader.core.transport.UdpConnection;
import com.rawreader.core.util.Hkdf;
import com.rawreader.core.util.RrpException;
import com.rawreader.core.util.Wire;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/** RRP 客户端：握手认证 + 加密会话 + 资源请求 / 文件上传下载。 */
public final class RrpClient implements Closeable {
    public static final int CHUNK = 32 * 1024;

    public interface ProgressListener {
        void onProgress(long done, long total);
    }

    public static final class Options {
        public String scheme = "tcp"; // tcp | udp
        public String host;
        public int port = 9527;
        public int timeoutMs = 8000;
        public KeyBundle clientKeys; // 需要私钥访问时使用，开放模式可为 null
        public KeyBundle serverPub;  // 可选：钉住的服务端公钥
    }

    public static final class Response {
        public int status;
        public String mime;
        public byte[] body;
    }

    private final Options opts;
    private Connection conn;
    private SessionCipher cipher;
    private final Object lock = new Object();
    private int nextStream = 1;
    private boolean encrypted;

    public RrpClient(Options opts) {
        this.opts = opts;
    }

    public void connect() throws IOException, RrpException {
        if ("udp".equalsIgnoreCase(opts.scheme)) {
            conn = UdpConnection.connect(opts.host, opts.port, opts.timeoutMs);
        } else {
            conn = TcpConnection.connect(opts.host, opts.port, opts.timeoutMs);
        }
        try {
            handshake();
        } catch (IOException | RrpException e) {
            close();
            throw e;
        }
    }

    private Frame readPlain() throws IOException, RrpException {
        Frame f = conn.read();
        if (f == null) throw new RrpException("连接被对端关闭");
        if (f.type == Frame.FrameType.ERR) {
            throw new RrpException(new String(f.payload, StandardCharsets.UTF_8));
        }
        return f;
    }

    private void handshake() throws IOException, RrpException {
        conn.send(new Frame(Frame.FrameType.HELLO, 0, 0, Wire.i32(1)));
        Frame ch = readPlain();
        if (ch.type != Frame.FrameType.CHALLENGE) throw new RrpException("握手异常：未收到挑战");
        AuthEnvelope.ParsedChallenge pc;
        try {
            pc = AuthEnvelope.parseChallenge(ch.payload);
        } catch (RuntimeException e) {
            throw new RrpException("服务端挑战校验失败: " + e.getMessage());
        }
        KeyBundle serverPub = pc.serverPub;
        if (opts.serverPub != null) {
            boolean match = Arrays.equals(opts.serverPub.kemMlPub, pc.serverPub.kemMlPub)
                    && Arrays.equals(opts.serverPub.kemXPub, pc.serverPub.kemXPub)
                    && Arrays.equals(opts.serverPub.signMlPub, pc.serverPub.signMlPub)
                    && Arrays.equals(opts.serverPub.signEdPub, pc.serverPub.signEdPub);
            if (!match) throw new RrpException("服务端公钥与设置里的凭据不匹配");
            serverPub = opts.serverPub;
        }
        KeyBundle clientKeys = (opts.clientKeys != null && opts.clientKeys.hasPrivate()) ? opts.clientKeys : null;
        AuthEnvelope.ClientAuth ca = AuthEnvelope.buildAuth(clientKeys, serverPub, pc.sessionId, pc.challenge);
        conn.send(new Frame(Frame.FrameType.AUTH, 0, 0, ca.payload));
        Frame ok = readPlain();
        if (ok.type != Frame.FrameType.AUTH_OK) throw new RrpException("认证失败");
        cipher = SessionCipher.forClient(ca.sessionKey);
        encrypted = true;
    }

    private void sendEnc(Frame f) throws IOException {
        conn.send(cipher.seal(f));
    }

    private Frame readEnc() throws IOException, RrpException {
        Frame in = conn.read();
        if (in == null) throw new RrpException("连接已断开");
        Frame f;
        try {
            f = cipher.open(in);
        } catch (RuntimeException e) {
            throw new RrpException("会话帧解密失败");
        }
        if (f.type == Frame.FrameType.ERR) {
            throw new RrpException(new String(f.payload, StandardCharsets.UTF_8));
        }
        return f;
    }

    public boolean isEncrypted() {
        return encrypted;
    }

    public Response get(String path) throws IOException, RrpException {
        synchronized (lock) {
            if (cipher == null) throw new RrpException("尚未连接");
            int stream = nextStream++;
            sendEnc(new Frame(Frame.FrameType.REQ, stream, 0, Wire.join(Wire.str("GET"), Wire.str(path))));
            Response resp = new Response();
            resp.mime = "application/octet-stream";
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            while (true) {
                Frame f = readEnc();
                if (f.streamId != stream) continue;
                if (f.type == Frame.FrameType.META) {
                    Wire.Reader r = new Wire.Reader(f.payload);
                    resp.status = r.i32();
                    resp.mime = r.str();
                    r.i64();
                    r.blobU16();
                } else if (f.type == Frame.FrameType.DATA) {
                    body.write(f.payload);
                } else if (f.type == Frame.FrameType.END) {
                    break;
                }
            }
            resp.body = body.toByteArray();
            return resp;
        }
    }

    public Response download(String path, File dest, ProgressListener listener) throws IOException, RrpException {
        synchronized (lock) {
            if (cipher == null) throw new RrpException("尚未连接");
            int stream = nextStream++;
            sendEnc(new Frame(Frame.FrameType.REQ, stream, 0, Wire.join(Wire.str("GET"), Wire.str(path))));
            FileOutputStream out = null;
            int status = 0;
            String mime = "application/octet-stream";
            long total = -1;
            long done = 0;
            try {
                while (true) {
                    Frame f = readEnc();
                    if (f.streamId != stream) continue;
                    if (f.type == Frame.FrameType.META) {
                        Wire.Reader r = new Wire.Reader(f.payload);
                        status = r.i32();
                        mime = r.str();
                        total = r.i64();
                        r.blobU16();
                        if (status == 200) {
                            File parent = dest.getAbsoluteFile().getParentFile();
                            if (parent != null && !parent.exists()) parent.mkdirs();
                            out = new FileOutputStream(dest);
                        }
                    } else if (f.type == Frame.FrameType.DATA) {
                        if (out != null) {
                            out.write(f.payload);
                            done += f.payload.length;
                            if (listener != null) listener.onProgress(done, total);
                        }
                    } else if (f.type == Frame.FrameType.END) {
                        break;
                    }
                }
            } finally {
                if (out != null) out.close();
            }
            if (status != 200) throw new RrpException("下载失败，状态码 " + status);
            Response resp = new Response();
            resp.status = status;
            resp.mime = mime;
            return resp;
        }
    }

    public void upload(File file, String remotePath, ProgressListener listener) throws IOException, RrpException {
        synchronized (lock) {
            if (cipher == null) throw new RrpException("尚未连接");
            long size = file.length();
            byte[] digest = sha256(file);
            int stream = nextStream++;
            sendEnc(new Frame(Frame.FrameType.FILE_BEGIN, stream, 0,
                    Wire.join(Wire.str(remotePath), Wire.i64(size), Wire.blobU16(digest))));
            waitFileAck(stream, 0);
            try (FileInputStream in = new FileInputStream(file)) {
                byte[] buf = new byte[CHUNK];
                int seq = 0;
                long done = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    byte[] chunk = new byte[n];
                    System.arraycopy(buf, 0, chunk, 0, n);
                    sendEnc(new Frame(Frame.FrameType.FILE_CHUNK, stream, seq, chunk));
                    waitFileAck(stream, seq + 1);
                    seq++;
                    done += n;
                    if (listener != null) listener.onProgress(done, size);
                }
                sendEnc(new Frame(Frame.FrameType.FILE_END, stream, seq, new byte[0]));
                waitFileAck(stream, seq + 1);
            }
        }
    }

    private void waitFileAck(int stream, int expectedSeq) throws IOException, RrpException {
        while (true) {
            Frame f = readEnc();
            if (f.streamId != stream) continue;
            if (f.type == Frame.FrameType.FILE_ACK) {
                if (f.seq != expectedSeq) throw new RrpException("上传确认序号不一致");
                return;
            }
            throw new RrpException("上传过程中收到意外帧类型 " + f.type);
        }
    }

    private static byte[] sha256(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (FileInputStream in = new FileInputStream(file)) {
                byte[] buf = new byte[CHUNK];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            return md.digest();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public void ping() throws IOException, RrpException {
        synchronized (lock) {
            if (cipher == null) throw new RrpException("尚未连接");
            int stream = nextStream++;
            sendEnc(new Frame(Frame.FrameType.PING, stream, 0, new byte[0]));
            while (true) {
                Frame f = readEnc();
                if (f.streamId == stream && f.type == Frame.FrameType.PONG) return;
            }
        }
    }

    @Override
    public void close() {
        if (conn != null) conn.close();
    }
}
