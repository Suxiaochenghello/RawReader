package com.rawreader.core.crypto;

import com.rawreader.core.util.Hkdf;
import com.rawreader.core.util.Wire;

/**
 * 密钥包：签名密钥（Ed25519 + ML-DSA-65）与密钥封装密钥（X25519 + ML-KEM-768）。
 * 序列化为单行文本，便于在设置页的“站点凭据字典”里复制粘贴。
 * 私钥格式： RRKEY1:edPriv:edPub:mlDsaPriv:mlDsaPub:xPriv:xPub:mlKemPriv:mlKemPub
 * 公钥格式： RRPUB1:edPub:mlDsaPub:xPub:mlKemPub
 */
public final class KeyBundle {
    public static final String PRIV_PREFIX = "RRKEY1:";
    public static final String PUB_PREFIX = "RRPUB1:";

    public byte[] signEdPriv;
    public byte[] signEdPub;
    public byte[] signMlPriv;
    public byte[] signMlPub;
    public byte[] kemXPriv;
    public byte[] kemXPub;
    public byte[] kemMlPriv;
    public byte[] kemMlPub;

    public KeyBundle() {
    }

    public boolean hasPrivate() {
        return signEdPriv != null && signMlPriv != null && kemXPriv != null && kemMlPriv != null;
    }

    /** 公钥指纹：签名公钥的 SHA-256 前 8 字节 hex，用于服务端按 keyId 查找允许的客户端。 */
    public String keyId() {
        byte[] h = Hkdf.sha256Concat(signEdPub, signMlPub);
        byte[] cut = new byte[8];
        System.arraycopy(h, 0, cut, 0, 8);
        return Wire.hex(cut);
    }

    public KeyBundle publicOnly() {
        KeyBundle k = new KeyBundle();
        k.signEdPub = signEdPub;
        k.signMlPub = signMlPub;
        k.kemXPub = kemXPub;
        k.kemMlPub = kemMlPub;
        return k;
    }

    public String encodePrivate() {
        if (!hasPrivate()) throw new IllegalStateException("not a private key bundle");
        return PRIV_PREFIX + Wire.b64(signEdPriv) + ":" + Wire.b64(signEdPub) + ":"
                + Wire.b64(signMlPriv) + ":" + Wire.b64(signMlPub) + ":"
                + Wire.b64(kemXPriv) + ":" + Wire.b64(kemXPub) + ":"
                + Wire.b64(kemMlPriv) + ":" + Wire.b64(kemMlPub);
    }

    public String encodePublic() {
        return PUB_PREFIX + Wire.b64(signEdPub) + ":" + Wire.b64(signMlPub) + ":"
                + Wire.b64(kemXPub) + ":" + Wire.b64(kemMlPub);
    }

    /** 同时接受私钥文本与公钥文本。 */
    public static KeyBundle decode(String text) {
        if (text == null) throw new IllegalArgumentException("empty key");
        String s = text.trim().replaceAll("\\s+", "");
        if (s.startsWith(PRIV_PREFIX)) {
            String[] p = s.substring(PRIV_PREFIX.length()).split(":");
            if (p.length != 8) throw new IllegalArgumentException("bad private key format");
            KeyBundle k = new KeyBundle();
            k.signEdPriv = Wire.unb64(p[0]);
            k.signEdPub = Wire.unb64(p[1]);
            k.signMlPriv = Wire.unb64(p[2]);
            k.signMlPub = Wire.unb64(p[3]);
            k.kemXPriv = Wire.unb64(p[4]);
            k.kemXPub = Wire.unb64(p[5]);
            k.kemMlPriv = Wire.unb64(p[6]);
            k.kemMlPub = Wire.unb64(p[7]);
            return k;
        }
        if (s.startsWith(PUB_PREFIX)) {
            String[] p = s.substring(PUB_PREFIX.length()).split(":");
            if (p.length != 4) throw new IllegalArgumentException("bad public key format");
            KeyBundle k = new KeyBundle();
            k.signEdPub = Wire.unb64(p[0]);
            k.signMlPub = Wire.unb64(p[1]);
            k.kemXPub = Wire.unb64(p[2]);
            k.kemMlPub = Wire.unb64(p[3]);
            return k;
        }
        throw new IllegalArgumentException("unknown key prefix");
    }

    public static boolean isKeyText(String s) {
        if (s == null) return false;
        String t = s.trim();
        return t.startsWith(PRIV_PREFIX) || t.startsWith(PUB_PREFIX);
    }
}
