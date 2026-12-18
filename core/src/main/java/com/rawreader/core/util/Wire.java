package com.rawreader.core.util;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** 简单的二进制编解码工具：大端整数、长度前缀字符串 / 字节块。 */
public final class Wire {
    private Wire() {
    }

    public static byte[] join(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) {
            if (p != null) n += p.length;
        }
        byte[] out = new byte[n];
        int off = 0;
        for (byte[] p : parts) {
            if (p == null) continue;
            System.arraycopy(p, 0, out, off, p.length);
            off += p.length;
        }
        return out;
    }

    public static byte[] u8(int v) {
        return new byte[]{(byte) v};
    }

    public static byte[] u16(int v) {
        return new byte[]{(byte) (v >>> 8), (byte) v};
    }

    public static byte[] i32(int v) {
        return new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }

    public static byte[] i64(long v) {
        byte[] b = new byte[8];
        for (int i = 7; i >= 0; i--) {
            b[i] = (byte) v;
            v >>>= 8;
        }
        return b;
    }

    /** 2 字节长度前缀 + UTF-8，适合短字符串（方法名、路径等）。 */
    public static byte[] str(String s) {
        byte[] b = s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
        if (b.length > 65535) throw new IllegalArgumentException("string too long");
        return join(u16(b.length), b);
    }

    /** 4 字节长度前缀 + 任意字节块。 */
    public static byte[] blob(byte[] b) {
        if (b == null) b = new byte[0];
        return join(i32(b.length), b);
    }

    /** 2 字节长度前缀 + 任意字节块（≤65535 字节）。 */
    public static byte[] blobU16(byte[] b) {
        if (b == null) b = new byte[0];
        if (b.length > 65535) throw new IllegalArgumentException("blob too large for u16");
        return join(u16(b.length), b);
    }

    public static final class Reader {
        private final byte[] data;
        private int pos;

        public Reader(byte[] data) {
            this.data = data;
        }

        public int remaining() {
            return data.length - pos;
        }

        public int position() {
            return pos;
        }

        public int u8() {
            need(1);
            return data[pos++] & 0xFF;
        }

        public int u16() {
            need(2);
            int v = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            pos += 2;
            return v;
        }

        public int i32() {
            need(4);
            int v = ((data[pos] & 0xFF) << 24) | ((data[pos + 1] & 0xFF) << 16)
                    | ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            pos += 4;
            return v;
        }

        public long i64() {
            long v = 0;
            need(8);
            for (int i = 0; i < 8; i++) {
                v = (v << 8) | (data[pos++] & 0xFFL);
            }
            return v;
        }

        public byte[] bytes(int n) {
            if (n < 0) throw new IllegalArgumentException("negative length");
            need(n);
            byte[] out = Arrays.copyOfRange(data, pos, pos + n);
            pos += n;
            return out;
        }

        public String str() {
            int n = u16();
            return new String(bytes(n), StandardCharsets.UTF_8);
        }

        public byte[] blob() {
            int n = i32();
            return bytes(n);
        }

        public byte[] blobU16() {
            int n = u16();
            return bytes(n);
        }

        public byte[] rest() {
            byte[] out = Arrays.copyOfRange(data, pos, data.length);
            pos = data.length;
            return out;
        }

        private void need(int n) {
            if (n < 0 || n > remaining()) throw new IllegalArgumentException("truncated data");
        }
    }

    public static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x & 0xFF));
        return sb.toString();
    }

    public static String b64(byte[] b) {
        return java.util.Base64.getEncoder().encodeToString(b);
    }

    public static byte[] unb64(String s) {
        return java.util.Base64.getDecoder().decode(s.trim());
    }

    public static ByteArrayOutputStream baos() {
        return new ByteArrayOutputStream();
    }
}
