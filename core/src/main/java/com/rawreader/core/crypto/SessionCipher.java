package com.rawreader.core.crypto;

import com.rawreader.core.protocol.Frame;
import com.rawreader.core.util.Hkdf;

/** 会话帧加密：每个方向独立计数 nonce + AES-256-GCM，帧头作为 AAD。 */
public final class SessionCipher {
    private final byte[] sendKey;
    private final byte[] recvKey;
    private long sendCounter = 0;
    private long recvCounter = 0;

    private SessionCipher(byte[] sendKey, byte[] recvKey) {
        this.sendKey = sendKey;
        this.recvKey = recvKey;
    }

    public static SessionCipher forClient(byte[] sessionKey) {
        return new SessionCipher(dirKey(sessionKey, "c2s"), dirKey(sessionKey, "s2c"));
    }

    public static SessionCipher forServer(byte[] sessionKey) {
        return new SessionCipher(dirKey(sessionKey, "s2c"), dirKey(sessionKey, "c2s"));
    }

    private static byte[] dirKey(byte[] sessionKey, String label) {
        return Hkdf.derive(sessionKey, new byte[0], "rrp/" + label + "/v1", 32);
    }

    private static byte[] nonce(long counter) {
        byte[] n = new byte[AesGcm.NONCE_LEN];
        for (int i = 0; i < 8; i++) {
            n[4 + i] = (byte) (counter >>> (56 - 8 * i));
        }
        return n;
    }

    public Frame seal(Frame plain) {
        byte[] n = nonce(sendCounter++);
        int flags = plain.flags | Frame.FLAG_ENCRYPTED;
        byte[] aad = Frame.Codec.header(plain.type, flags, plain.streamId, plain.seq, plain.payload.length + 16);
        byte[] ct = AesGcm.encrypt(sendKey, n, plain.payload, aad);
        Frame out = new Frame(plain.type, plain.streamId, plain.seq, ct);
        out.flags = flags;
        return out;
    }

    public Frame open(Frame enc) {
        if ((enc.flags & Frame.FLAG_ENCRYPTED) == 0) {
            throw new IllegalArgumentException("plaintext frame not allowed here");
        }
        byte[] n = nonce(recvCounter++);
        byte[] aad = Frame.Codec.header(enc.type, enc.flags, enc.streamId, enc.seq, enc.payload.length);
        byte[] pt;
        try {
            pt = AesGcm.decrypt(recvKey, n, enc.payload, aad);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("decrypt failed");
        }
        Frame out = new Frame(enc.type, enc.streamId, enc.seq, pt);
        out.flags = enc.flags & ~Frame.FLAG_ENCRYPTED;
        return out;
    }
}
