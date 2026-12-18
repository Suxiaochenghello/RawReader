package com.rawreader.core.crypto;

import com.rawreader.core.protocol.Frame;
import com.rawreader.core.util.Hkdf;
import com.rawreader.core.util.Wire;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;

/**
 * 双层签名信封（挑战-应答）：
 * inner = "RRI1" + flags + challenge + sessionSeed + innerSig(challenge)
 * cipher = AES-GCM(envelopeKey, inner)，envelopeKey 由混合 KEM 共享密钥导出
 * AUTH  = flags + keyId + (ephX25519 || mlkemCt || nonce || cipher) + outerSig(上述整段密文)
 * 服务端：验外层签名 → 解密 → 验内层签名 → 常量时间比对 challenge → 导出会话密钥。
 */
public final class AuthEnvelope {
    public static final int CHALLENGE_LEN = 4096;
    public static final int SESSION_SEED_LEN = 32;
    public static final int VERSION = 1;
    private static final byte[] INNER_MAGIC = {'R', 'R', 'I', '1'};
    private static final byte[] CHALLENGE_SIGN_CONTEXT = "RRP-CHALLENGE".getBytes(StandardCharsets.UTF_8);
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private AuthEnvelope() {
    }

    public static byte[] randomChallenge() {
        SecureRandom rnd = new SecureRandom();
        byte[] c = new byte[CHALLENGE_LEN];
        for (int i = 0; i < CHALLENGE_LEN; i++) c[i] = (byte) ALPHABET.charAt(rnd.nextInt(ALPHABET.length()));
        return c;
    }

    public static byte[] randomSessionSeed() {
        byte[] s = new byte[SESSION_SEED_LEN];
        new SecureRandom().nextBytes(s);
        return s;
    }

    private static byte[] u16blob(byte[] b) {
        if (b == null) b = new byte[0];
        if (b.length > 65535) throw new IllegalArgumentException("blob too large for u16");
        return Wire.join(Wire.u16(b.length), b);
    }

    // ---------------- CHALLENGE ----------------

    public static final class ParsedChallenge {
        public int sessionId;
        public byte[] challenge;
        public KeyBundle serverPub;
        public byte[] serverSig;
    }

    public static byte[] buildChallenge(int sessionId, byte[] challenge, KeyBundle serverKeys) {
        byte[] sig = HybridCrypto.sign(serverKeys, challengeSignedData(sessionId, challenge));
        byte[] payload = Wire.join(
                Wire.u8(VERSION),
                Wire.i32(sessionId),
                u16blob(challenge),
                u16blob(serverKeys.kemMlPub),
                u16blob(serverKeys.kemXPub),
                u16blob(serverKeys.signMlPub),
                u16blob(serverKeys.signEdPub),
                u16blob(sig));
        return payload;
    }

    private static byte[] challengeSignedData(int sessionId, byte[] challenge) {
        return Wire.join(CHALLENGE_SIGN_CONTEXT, Wire.i32(sessionId), challenge);
    }

    public static ParsedChallenge parseChallenge(byte[] payload) {
        Wire.Reader r = new Wire.Reader(payload);
        int ver = r.u8();
        if (ver != VERSION) throw new IllegalArgumentException("unsupported protocol version");
        ParsedChallenge pc = new ParsedChallenge();
        pc.sessionId = r.i32();
        pc.challenge = r.blobU16();
        if (pc.challenge.length != CHALLENGE_LEN) throw new IllegalArgumentException("bad challenge length");
        KeyBundle pub = new KeyBundle();
        pub.kemMlPub = r.blobU16();
        pub.kemXPub = r.blobU16();
        pub.signMlPub = r.blobU16();
        pub.signEdPub = r.blobU16();
        pc.serverSig = r.blobU16();
        if (r.remaining() != 0) throw new IllegalArgumentException("trailing challenge bytes");
        if (!HybridCrypto.verify(pub, challengeSignedData(pc.sessionId, pc.challenge), pc.serverSig)) {
            throw new IllegalArgumentException("server signature invalid");
        }
        pc.serverPub = pub;
        return pc;
    }

    // ---------------- 客户端构造 AUTH ----------------

    public static final class ClientAuth {
        public byte[] payload;
        public byte[] sessionKey;
    }

    /**
     * @param clientKeys 有私钥的客户端密钥（需要私钥访问模式）；开放模式传 null
     * @param serverPub  服务端公钥（来自 CHALLENGE 帧，或客户端凭据里钉住的公钥）
     */
    public static ClientAuth buildAuth(KeyBundle clientKeys, KeyBundle serverPub, int sessionId, byte[] challenge) {
        boolean signed = clientKeys != null && clientKeys.hasPrivate();
        byte[] seed = randomSessionSeed();
        byte[] innerSig = signed ? HybridCrypto.sign(clientKeys, challenge) : new byte[0];
        byte[] inner = Wire.join(
                INNER_MAGIC,
                Wire.u8(signed ? 1 : 0),
                u16blob(challenge),
                seed,
                u16blob(innerSig));

        HybridCrypto.Encapsulated enc = HybridCrypto.encapsulate(serverPub);
        byte[] salt = Hkdf.sha256(challenge);
        byte[] envelopeKey = Hkdf.derive(enc.rawSecret, salt, "rrp/envelope/v1", 32);
        byte[] nonce = new byte[AesGcm.NONCE_LEN];
        new SecureRandom().nextBytes(nonce);
        byte[] ct = AesGcm.encrypt(envelopeKey, nonce, inner, null);

        byte[] prefix = Wire.join(
                enc.ephX25519Pub,
                u16blob(enc.mlkemCt),
                nonce,
                Wire.i32(ct.length),
                ct);
        byte[] keyId = signed ? clientKeys.keyId().getBytes(StandardCharsets.UTF_8) : new byte[0];
        byte[] outerSig = signed ? HybridCrypto.sign(clientKeys, prefix) : new byte[0];

        ClientAuth out = new ClientAuth();
        out.payload = Wire.join(
                Wire.u8(signed ? 1 : 0),
                u16blob(keyId),
                prefix,
                u16blob(outerSig));
        out.sessionKey = Hkdf.derive(Wire.join(enc.rawSecret, seed), salt, "rrp/session/v1", 32);
        return out;
    }

    // ---------------- 服务端校验 AUTH ----------------

    public static final class ServerAuth {
        public byte[] sessionKey;
        public String clientKeyId;
    }

    public static ServerAuth verifyAuth(byte[] payload, boolean requireKey, KeyBundle serverPriv,
                                        Map<String, KeyBundle> allowedClients, byte[] expectedChallenge) {
        try {
            Wire.Reader r = new Wire.Reader(payload);
            int flags = r.u8();
            boolean signed = (flags & 1) != 0;
            int keyIdLen = r.u16();
            String keyId = new String(r.bytes(keyIdLen), StandardCharsets.UTF_8);

            int prefixStart = r.position();
            byte[] ephPub = r.bytes(HybridCrypto.X_KEY_LEN);
            byte[] mlkemCt = r.blobU16();
            byte[] nonce = r.bytes(AesGcm.NONCE_LEN);
            int ctLen = r.i32();
            byte[] ct = r.bytes(ctLen);
            int prefixEnd = r.position();
            byte[] outerSig = r.blobU16();
            if (r.remaining() != 0) throw new IllegalArgumentException("trailing auth bytes");

            byte[] prefix = new byte[prefixEnd - prefixStart];
            System.arraycopy(payload, prefixStart, prefix, 0, prefix.length);

            KeyBundle clientPub = null;
            if (requireKey) {
                if (!signed) throw new IllegalArgumentException("auth failed");
                if (allowedClients == null) throw new IllegalArgumentException("auth failed");
                clientPub = allowedClients.get(keyId);
                if (clientPub == null) throw new IllegalArgumentException("auth failed");
                if (!HybridCrypto.verify(clientPub, prefix, outerSig)) {
                    throw new IllegalArgumentException("auth failed");
                }
            }

            byte[] rawSecret = HybridCrypto.decapsulate(serverPriv, ephPub, mlkemCt);
            byte[] salt = Hkdf.sha256(expectedChallenge);
            byte[] envelopeKey = Hkdf.derive(rawSecret, salt, "rrp/envelope/v1", 32);
            byte[] inner = AesGcm.decrypt(envelopeKey, nonce, ct, null);

            Wire.Reader ir = new Wire.Reader(inner);
            byte[] magic = ir.bytes(4);
            if (magic[0] != INNER_MAGIC[0] || magic[1] != INNER_MAGIC[1]
                    || magic[2] != INNER_MAGIC[2] || magic[3] != INNER_MAGIC[3]) {
                throw new IllegalArgumentException("auth failed");
            }
            int innerFlags = ir.u8();
            byte[] challenge = ir.blobU16();
            byte[] seed = ir.bytes(SESSION_SEED_LEN);
            byte[] innerSig = ir.blobU16();
            if (ir.remaining() != 0) throw new IllegalArgumentException("auth failed");

            if (requireKey) {
                if ((innerFlags & 1) == 0) throw new IllegalArgumentException("auth failed");
                if (!HybridCrypto.verify(clientPub, challenge, innerSig)) {
                    throw new IllegalArgumentException("auth failed");
                }
            }
            if (!Hkdf.constantTimeEquals(challenge, expectedChallenge)) {
                throw new IllegalArgumentException("auth failed");
            }

            ServerAuth out = new ServerAuth();
            out.clientKeyId = keyId;
            out.sessionKey = Hkdf.derive(Wire.join(rawSecret, seed), salt, "rrp/session/v1", 32);
            return out;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("auth failed");
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("auth failed");
        }
    }

    public static Frame errFrame(int streamId, String code) {
        return new Frame(Frame.FrameType.ERR, streamId, 0, code.getBytes(StandardCharsets.UTF_8));
    }
}
