package com.rawreader.core.transport;

/**
 * UDP 可靠层数据报格式（≤1200 字节，避免 IP 分片）。
 * 头部 16 字节：'R','U',ver(1),kind(1),session(4),frameSeq(4),fragIndex(2),fragCount(2)
 * - DATA(kind=0)：fragIndex / fragCount 有效，后跟 ≤1100 字节分片负载
 * - ACK (kind=1)：确认某帧的某个分片（fragIndex），无负载
 * frameSeq 每帧递增一次，同一帧的所有分片共享同一 frameSeq。
 */
final class UdpDatagram {
    static final byte K_DATA = 0;
    static final byte K_ACK = 1;
    static final int HEADER_LEN = 16;
    static final int MAX_PAYLOAD = 1100;

    private UdpDatagram() {
    }

    static byte[] data(int sessionId, int seq, int fragIndex, int fragCount, byte[] payload, int off, int len) {
        byte[] out = new byte[HEADER_LEN + len];
        out[0] = 'R';
        out[1] = 'U';
        out[2] = 1;
        out[3] = K_DATA;
        putInt(out, 4, sessionId);
        putInt(out, 8, seq);
        out[12] = (byte) (fragIndex >>> 8);
        out[13] = (byte) fragIndex;
        out[14] = (byte) (fragCount >>> 8);
        out[15] = (byte) fragCount;
        System.arraycopy(payload, off, out, HEADER_LEN, len);
        return out;
    }

    static byte[] ack(int sessionId, int seq, int fragIndex) {
        byte[] out = new byte[HEADER_LEN];
        out[0] = 'R';
        out[1] = 'U';
        out[2] = 1;
        out[3] = K_ACK;
        putInt(out, 4, sessionId);
        putInt(out, 8, seq);
        out[12] = (byte) (fragIndex >>> 8);
        out[13] = (byte) fragIndex;
        return out;
    }

    static final class Parsed {
        byte kind;
        int sessionId;
        int seq;
        int fragIndex;
        int fragCount;
        byte[] payload;
    }

    static Parsed parse(byte[] buf, int len) {
        if (len < HEADER_LEN) return null;
        if (buf[0] != 'R' || buf[1] != 'U' || buf[2] != 1) return null;
        Parsed p = new Parsed();
        p.kind = buf[3];
        p.sessionId = getInt(buf, 4);
        p.seq = getInt(buf, 8);
        p.fragIndex = ((buf[12] & 0xFF) << 8) | (buf[13] & 0xFF);
        p.fragCount = ((buf[14] & 0xFF) << 8) | (buf[15] & 0xFF);
        if (p.kind == K_DATA) {
            p.payload = new byte[len - HEADER_LEN];
            System.arraycopy(buf, HEADER_LEN, p.payload, 0, p.payload.length);
        }
        return p;
    }

    static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }

    static int getInt(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    /** 按帧序号重组分片；发送端每帧一个 frameSeq，停等逐片确认。 */
    static final class Reassembly {
        private int nextSeq = 1;   // 下一期待的新帧序号
        private int curSeq = -1;   // 正在重组中的帧序号
        private int fragCount = 0;
        private byte[][] frags;
        private int received = 0;

        synchronized byte[] accept(int seq, int fragIndex, int count, byte[] payload) {
            if (seq < nextSeq) return null; // 已交付帧的重传分片
            if (seq != curSeq || frags == null) {
                curSeq = seq;
                fragCount = Math.max(1, count);
                frags = new byte[fragCount][];
                received = 0;
            }
            if (fragIndex < 0 || fragIndex >= fragCount || count != fragCount) return null;
            if (frags[fragIndex] == null) {
                frags[fragIndex] = payload;
                received++;
            }
            if (received < fragCount) return null;
            int total = 0;
            for (byte[] f : frags) total += f.length;
            byte[] out = new byte[total];
            int off = 0;
            for (byte[] f : frags) {
                System.arraycopy(f, 0, out, off, f.length);
                off += f.length;
            }
            frags = null;
            received = 0;
            curSeq = -1;
            nextSeq = seq + 1;
            return out;
        }
    }
}
