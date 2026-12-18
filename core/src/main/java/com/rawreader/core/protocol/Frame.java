package com.rawreader.core.protocol;

import com.rawreader.core.util.Wire;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** RRP 帧：20 字节固定头 + 负载。 */
public final class Frame {
    public int type;
    public int flags;
    public int streamId;
    public int seq;
    public byte[] payload;

    public Frame() {
    }

    public Frame(int type, int streamId, int seq, byte[] payload) {
        this.type = type;
        this.streamId = streamId;
        this.seq = seq;
        this.payload = payload == null ? new byte[0] : payload;
    }

    public static final class FrameType {
        public static final int HELLO = 1;
        public static final int CHALLENGE = 2;
        public static final int AUTH = 3;
        public static final int AUTH_OK = 4;
        public static final int ERR = 5;
        public static final int REQ = 6;
        public static final int META = 7;
        public static final int DATA = 8;
        public static final int END = 9;
        public static final int PING = 10;
        public static final int PONG = 11;
        public static final int FILE_BEGIN = 20;
        public static final int FILE_CHUNK = 21;
        public static final int FILE_END = 22;
        public static final int FILE_ACK = 23;

        private FrameType() {
        }
    }

    public static final int FLAG_ENCRYPTED = 1;

    public static final class Codec {
        public static final int HEADER_LEN = 20;
        public static final byte[] MAGIC = {'R', 'R', 'P', '1'};
        public static final int VERSION = 1;

        private Codec() {
        }

        public static byte[] header(int type, int flags, int streamId, int seq, int payloadLen) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(HEADER_LEN);
            out.write(MAGIC, 0, 4);
            out.write(VERSION);
            out.write(type & 0xFF);
            out.write((flags >>> 8) & 0xFF);
            out.write(flags & 0xFF);
            writeInt(out, streamId);
            writeInt(out, seq);
            writeInt(out, payloadLen);
            return out.toByteArray();
        }

        public static byte[] encode(Frame f) {
            byte[] h = header(f.type, f.flags, f.streamId, f.seq, f.payload.length);
            return Wire.join(h, f.payload);
        }

        public static Frame decode(byte[] data) {
            if (data.length < HEADER_LEN) throw new IllegalArgumentException("frame too short");
            if (data[0] != MAGIC[0] || data[1] != MAGIC[1] || data[2] != MAGIC[2] || data[3] != MAGIC[3]) {
                throw new IllegalArgumentException("bad magic");
            }
            if ((data[4] & 0xFF) != VERSION) throw new IllegalArgumentException("unsupported frame version");
            Frame f = new Frame();
            f.type = data[5] & 0xFF;
            f.flags = ((data[6] & 0xFF) << 8) | (data[7] & 0xFF);
            f.streamId = readInt(data, 8);
            f.seq = readInt(data, 12);
            int len = readInt(data, 16);
            if (len < 0 || len != data.length - HEADER_LEN) throw new IllegalArgumentException("bad frame length");
            f.payload = new byte[len];
            System.arraycopy(data, HEADER_LEN, f.payload, 0, len);
            return f;
        }

        public static void write(OutputStream out, Frame f) throws IOException {
            byte[] h = header(f.type, f.flags, f.streamId, f.seq, f.payload.length);
            out.write(h);
            out.write(f.payload);
            out.flush();
        }

        /** 读到流结束返回 null。 */
        public static Frame read(InputStream in) throws IOException {
            byte[] h = new byte[HEADER_LEN];
            int off = 0;
            while (off < HEADER_LEN) {
                int n = in.read(h, off, HEADER_LEN - off);
                if (n < 0) {
                    if (off == 0) return null;
                    throw new IOException("truncated frame header");
                }
                off += n;
            }
            if (h[0] != MAGIC[0] || h[1] != MAGIC[1] || h[2] != MAGIC[2] || h[3] != MAGIC[3]) {
                throw new IOException("bad frame magic");
            }
            if ((h[4] & 0xFF) != VERSION) throw new IOException("unsupported frame version");
            int len = readInt(h, 16);
            if (len < 0 || len > 64 * 1024 * 1024) throw new IOException("bad frame length: " + len);
            byte[] payload = new byte[len];
            int got = 0;
            while (got < len) {
                int n = in.read(payload, got, len - got);
                if (n < 0) throw new IOException("truncated frame payload");
                got += n;
            }
            Frame f = new Frame();
            f.type = h[5] & 0xFF;
            f.flags = ((h[6] & 0xFF) << 8) | (h[7] & 0xFF);
            f.streamId = readInt(h, 8);
            f.seq = readInt(h, 12);
            f.payload = payload;
            return f;
        }

        private static void writeInt(ByteArrayOutputStream out, int v) {
            out.write((v >>> 24) & 0xFF);
            out.write((v >>> 16) & 0xFF);
            out.write((v >>> 8) & 0xFF);
            out.write(v & 0xFF);
        }

        public static int readInt(byte[] b, int off) {
            return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                    | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
        }
    }
}
