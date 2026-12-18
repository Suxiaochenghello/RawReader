package com.rawreader.core.transport;

import com.rawreader.core.protocol.Frame;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.security.SecureRandom;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 服务端 UDP 可靠层：接收分片、逐片回 ACK、按帧重组，每个客户端会话一个处理线程。 */
public final class UdpServer implements Closeable {
    private static final int ACK_TIMEOUT_MS = 600;
    private static final int MAX_RETRY = 8;

    private final String bindHost;
    private final int port;
    private final ConnectionHandler handler;
    private DatagramSocket socket;
    private volatile boolean running;
    private Thread rx;
    private final ConcurrentHashMap<String, ServerConn> conns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ServerConn> sendSessions = new ConcurrentHashMap<>();

    public UdpServer(String bindHost, int port, ConnectionHandler handler) {
        this.bindHost = bindHost;
        this.port = port;
        this.handler = handler;
    }

    public void start() throws IOException {
        socket = new DatagramSocket(new InetSocketAddress(bindHost, port));
        socket.setReceiveBufferSize(1024 * 1024);
        running = true;
        rx = new Thread(this::rxLoop, "rrp-udp-server-" + port);
        rx.setDaemon(true);
        rx.start();
    }

    public int getPort() {
        return socket != null ? socket.getLocalPort() : port;
    }

    private static String addrKey(SocketAddress a) {
        return a.toString();
    }

    private void rxLoop() {
        byte[] buf = new byte[2048];
        while (running) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                socket.receive(p);
                UdpDatagram.Parsed d = UdpDatagram.parse(p.getData(), p.getLength());
                if (d == null) continue;
                String ak = addrKey(p.getSocketAddress());
                if (d.kind == UdpDatagram.K_ACK) {
                    ServerConn c = sendSessions.get(ak + "#" + d.sessionId);
                    if (c != null) c.onAck(d.seq, d.fragIndex);
                } else if (d.kind == UdpDatagram.K_DATA) {
                    byte[] ack = UdpDatagram.ack(d.sessionId, d.seq, d.fragIndex);
                    socket.send(new DatagramPacket(ack, ack.length, p.getSocketAddress()));
                    String key = ak + "#" + d.sessionId;
                    ServerConn c = conns.get(key);
                    if (c == null) {
                        synchronized (conns) {
                            c = conns.get(key);
                            if (c == null) {
                                c = new ServerConn(p.getSocketAddress(), d.sessionId);
                                conns.put(key, c);
                                sendSessions.put(ak + "#" + c.serverSession, c);
                                c.startWorker();
                            }
                        }
                    }
                    c.offer(d);
                }
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    @Override
    public void close() {
        running = false;
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
    }

    private final class ServerConn implements Connection {
        final SocketAddress remote;
        final int clientSession;
        final int serverSession;
        private int sendSeq = 1;
        private final Object sendLock = new Object();
        private final Object ackLock = new Object();
        private int ackSeq = 0;
        private long ackMask = 0;
        private volatile boolean open = true;
        private final BlockingQueue<Frame> incoming = new LinkedBlockingQueue<>();
        private final UdpDatagram.Reassembly reassembly = new UdpDatagram.Reassembly();

        ServerConn(SocketAddress remote, int clientSession) {
            this.remote = remote;
            this.clientSession = clientSession;
            int sid = new SecureRandom().nextInt();
            if (sid == 0) sid = 1;
            this.serverSession = sid;
        }

        void startWorker() {
            Thread t = new Thread(() -> {
                try {
                    handler.handle(this);
                } catch (Exception ignored) {
                } finally {
                    close();
                }
            }, "rrp-udp-conn");
            t.setDaemon(true);
            t.start();
        }

        void offer(UdpDatagram.Parsed d) {
            byte[] full = reassembly.accept(d.seq, d.fragIndex, d.fragCount, d.payload);
            if (full == null) return;
            try {
                incoming.offer(Frame.Codec.decode(full));
            } catch (RuntimeException ignored) {
            }
        }

        void onAck(int seq, int fragIndex) {
            synchronized (ackLock) {
                if (seq > ackSeq) {
                    ackSeq = seq;
                    ackMask = 0;
                }
                if (seq == ackSeq && fragIndex >= 0 && fragIndex < 64) {
                    ackMask |= (1L << fragIndex);
                }
                ackLock.notifyAll();
            }
        }

        @Override
        public void send(Frame f) throws IOException {
            byte[] data = Frame.Codec.encode(f);
            synchronized (sendLock) {
                if (!open) throw new IOException("connection closed");
                int total = Math.max(1, (data.length + UdpDatagram.MAX_PAYLOAD - 1) / UdpDatagram.MAX_PAYLOAD);
                int seq = sendSeq++;
                for (int i = 0; i < total; i++) {
                    int off = i * UdpDatagram.MAX_PAYLOAD;
                    int len = Math.min(UdpDatagram.MAX_PAYLOAD, data.length - off);
                    boolean ok = false;
                    for (int attempt = 0; attempt < MAX_RETRY && !ok; attempt++) {
                        byte[] dg = UdpDatagram.data(serverSession, seq, i, total, data, off, len);
                        socket.send(new DatagramPacket(dg, dg.length, remote));
                        ok = waitAck(seq, i, ACK_TIMEOUT_MS);
                    }
                    if (!ok) throw new IOException("udp ack timeout");
                }
            }
        }

        private boolean waitAck(int seq, int fragIndex, long timeoutMs) {
            long deadline = System.currentTimeMillis() + timeoutMs;
            synchronized (ackLock) {
                while (true) {
                    if (seq < ackSeq
                            || (seq == ackSeq && ackMask != 0 && (ackMask & (1L << fragIndex)) != 0)) {
                        return true;
                    }
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0) return false;
                    try {
                        ackLock.wait(left);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            }
        }

        @Override
        public Frame read() throws IOException {
            while (true) {
                try {
                    Frame f = incoming.poll(200, TimeUnit.MILLISECONDS);
                    if (f != null) return f;
                    if (!open) return incoming.poll();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }

        @Override
        public void close() {
            if (!open) return;
            open = false;
            String ak = addrKey(remote);
            conns.remove(ak + "#" + clientSession);
            sendSessions.remove(ak + "#" + serverSession);
        }
    }
}
