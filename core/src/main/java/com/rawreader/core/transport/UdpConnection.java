package com.rawreader.core.transport;

import com.rawreader.core.protocol.Frame;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;

/** 客户端 UDP 可靠连接：按帧分片 + 逐片停等确认 + 超时重传。 */
public final class UdpConnection implements Connection {
    private static final int ACK_TIMEOUT_MS = 600;
    private static final int MAX_RETRY = 8;

    private final DatagramSocket socket;
    private final int sendSession;
    private int sendSeq = 1;
    private final Object sendLock = new Object();
    private final Object ackLock = new Object();
    private int ackSeq = 0;
    private long ackMask = 0;
    private volatile boolean open = true;
    private final BlockingQueue<Frame> incoming = new LinkedBlockingQueue<>();
    private final ConcurrentHashMap<Integer, UdpDatagram.Reassembly> reassembly = new ConcurrentHashMap<>();
    private final Thread rx;

    private UdpConnection(DatagramSocket socket, int sendSession) {
        this.socket = socket;
        this.sendSession = sendSession;
        this.rx = new Thread(this::rxLoop, "rrp-udp-rx");
        this.rx.setDaemon(true);
        this.rx.start();
    }

    public static UdpConnection connect(String host, int port, int timeoutMs) throws IOException {
        InetSocketAddress addr = new InetSocketAddress(host, port);
        if (addr.isUnresolved()) throw new IOException("unknown host: " + host);
        DatagramSocket s = new DatagramSocket();
        s.connect(addr);
        int sid = new SecureRandom().nextInt();
        if (sid == 0) sid = 1;
        return new UdpConnection(s, sid);
    }

    private void rxLoop() {
        byte[] buf = new byte[2048];
        while (open) {
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                socket.receive(p);
                UdpDatagram.Parsed d = UdpDatagram.parse(p.getData(), p.getLength());
                if (d == null) continue;
                if (d.kind == UdpDatagram.K_ACK) {
                    onAck(d.seq, d.fragIndex);
                } else if (d.kind == UdpDatagram.K_DATA) {
                    byte[] ack = UdpDatagram.ack(d.sessionId, d.seq, d.fragIndex);
                    socket.send(new DatagramPacket(ack, ack.length));
                    UdpDatagram.Reassembly ra = reassembly.computeIfAbsent(d.sessionId, k -> new UdpDatagram.Reassembly());
                    byte[] full = ra.accept(d.seq, d.fragIndex, d.fragCount, d.payload);
                    if (full != null) {
                        try {
                            incoming.offer(Frame.Codec.decode(full));
                        } catch (RuntimeException ignored) {
                        }
                    }
                }
            } catch (IOException e) {
                if (!open) break;
            }
        }
    }

    private void onAck(int seq, int fragIndex) {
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
                    byte[] dg = UdpDatagram.data(sendSession, seq, i, total, data, off, len);
                    socket.send(new DatagramPacket(dg, dg.length));
                    ok = waitAck(seq, i, ACK_TIMEOUT_MS);
                }
                if (!ok) throw new IOException("udp ack timeout");
            }
        }
    }

    @Override
    public Frame read() throws IOException {
        while (true) {
            try {
                Frame f = incoming.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS);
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
        open = false;
        try {
            socket.close();
        } catch (Exception ignored) {
        }
        rx.interrupt();
    }
}
