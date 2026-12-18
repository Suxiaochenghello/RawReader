package com.rawreader.core.crypto;

import com.rawreader.core.util.Wire;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.SecretWithEncapsulation;
import org.bouncycastle.crypto.generators.MLDSAKeyPairGenerator;
import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator;
import org.bouncycastle.crypto.kems.MLKEMExtractor;
import org.bouncycastle.crypto.kems.MLKEMGenerator;
import org.bouncycastle.crypto.params.MLDSAKeyGenerationParameters;
import org.bouncycastle.crypto.params.MLDSAKeyParameters;
import org.bouncycastle.crypto.params.MLDSAParameters;
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters;
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters;
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters;
import org.bouncycastle.crypto.params.MLKEMParameters;
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters;
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters;
import org.bouncycastle.crypto.signers.MLDSASigner;
import org.bouncycastle.math.ec.rfc7748.X25519;
import org.bouncycastle.math.ec.rfc8032.Ed25519;

import java.security.SecureRandom;

/** 混合密码原语：ML-KEM-768 + X25519，ML-DSA-65 + Ed25519。全部走 Bouncy Castle 轻量 API。 */
public final class HybridCrypto {
    public static final int ED_SIG_LEN = 64;
    public static final int MLDSA_SIG_LEN = 3309;
    public static final int HYBRID_SIG_LEN = ED_SIG_LEN + MLDSA_SIG_LEN;
    public static final int X_KEY_LEN = 32;
    public static final int MLKEM_CT_LEN = 1088;
    public static final int MLKEM_PUB_LEN = 1184;
    public static final int MLDSA_PUB_LEN = 1952;
    public static final int RAW_SECRET_LEN = 64;

    private HybridCrypto() {
    }

    public static KeyBundle generateKeyBundle() {
        SecureRandom rnd = new SecureRandom();
        KeyBundle k = new KeyBundle();
        try {
            k.signEdPriv = new byte[Ed25519.SECRET_KEY_SIZE];
            Ed25519.generatePrivateKey(rnd, k.signEdPriv);
            k.signEdPub = new byte[Ed25519.PUBLIC_KEY_SIZE];
            Ed25519.generatePublicKey(k.signEdPriv, 0, k.signEdPub, 0);

            k.kemXPriv = new byte[X_KEY_LEN];
            X25519.generatePrivateKey(rnd, k.kemXPriv);
            k.kemXPub = new byte[X_KEY_LEN];
            X25519.generatePublicKey(k.kemXPriv, 0, k.kemXPub, 0);

            MLKEMKeyPairGenerator kpg = new MLKEMKeyPairGenerator();
            kpg.init(new MLKEMKeyGenerationParameters(rnd, MLKEMParameters.ml_kem_768));
            AsymmetricCipherKeyPair kp = kpg.generateKeyPair();
            k.kemMlPriv = ((MLKEMPrivateKeyParameters) kp.getPrivate()).getEncoded();
            k.kemMlPub = ((MLKEMPublicKeyParameters) kp.getPublic()).getEncoded();

            MLDSAKeyPairGenerator dpg = new MLDSAKeyPairGenerator();
            dpg.init(new MLDSAKeyGenerationParameters(rnd, MLDSAParameters.ml_dsa_65));
            AsymmetricCipherKeyPair dp = dpg.generateKeyPair();
            k.signMlPriv = ((MLDSAPrivateKeyParameters) dp.getPrivate()).getEncoded();
            k.signMlPub = ((MLDSAPublicKeyParameters) dp.getPublic()).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("key generation failed", e);
        }
        return k;
    }

    public static byte[] sign(KeyBundle keys, byte[] msg) {
        if (!keys.hasPrivate()) throw new IllegalArgumentException("signing requires private key");
        try {
            byte[] edSig = new byte[ED_SIG_LEN];
            Ed25519.sign(keys.signEdPriv, 0, msg, 0, msg.length, edSig, 0);
            MLDSASigner signer = new MLDSASigner();
            signer.init(true, new MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, keys.signMlPriv));
            signer.update(msg, 0, msg.length);
            byte[] pqSig = signer.generateSignature();
            return Wire.join(edSig, pqSig);
        } catch (Exception e) {
            throw new IllegalStateException("sign failed", e);
        }
    }

    public static boolean verify(KeyBundle pub, byte[] msg, byte[] sig) {
        if (sig == null || sig.length != HYBRID_SIG_LEN) return false;
        try {
            byte[] edSig = new byte[ED_SIG_LEN];
            System.arraycopy(sig, 0, edSig, 0, ED_SIG_LEN);
            if (!Ed25519.verify(edSig, 0, pub.signEdPub, 0, msg, 0, msg.length)) return false;
            byte[] pqSig = new byte[MLDSA_SIG_LEN];
            System.arraycopy(sig, ED_SIG_LEN, pqSig, 0, MLDSA_SIG_LEN);
            MLDSASigner signer = new MLDSASigner();
            signer.init(false, new MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_65, pub.signMlPub));
            signer.update(msg, 0, msg.length);
            return signer.verifySignature(pqSig);
        } catch (Exception e) {
            return false;
        }
    }

    /** 客户端侧：用服务端 KEM 公钥做混合封装（临时 X25519 + ML-KEM-768）。 */
    public static final class Encapsulated {
        public byte[] ephX25519Pub;
        public byte[] mlkemCt;
        public byte[] rawSecret;
    }

    public static Encapsulated encapsulate(KeyBundle serverPub) {
        SecureRandom rnd = new SecureRandom();
        Encapsulated out = new Encapsulated();
        try {
            byte[] ephPriv = new byte[X_KEY_LEN];
            X25519.generatePrivateKey(rnd, ephPriv);
            out.ephX25519Pub = new byte[X_KEY_LEN];
            X25519.generatePublicKey(ephPriv, 0, out.ephX25519Pub, 0);
            byte[] xShared = new byte[32];
            if (!X25519.calculateAgreement(ephPriv, 0, serverPub.kemXPub, 0, xShared, 0)) {
                throw new IllegalStateException("x25519 agreement failed");
            }
            SecretWithEncapsulation sw = new MLKEMGenerator(rnd)
                    .generateEncapsulated(new MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_768, serverPub.kemMlPub));
            out.mlkemCt = sw.getEncapsulation();
            out.rawSecret = Wire.join(xShared, sw.getSecret());
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("encapsulate failed", e);
        }
    }

    /** 服务端侧：用服务端 KEM 私钥解封装，得到同一份 rawSecret。 */
    public static byte[] decapsulate(KeyBundle serverPriv, byte[] ephX25519Pub, byte[] mlkemCt) {
        try {
            byte[] xShared = new byte[32];
            if (!X25519.calculateAgreement(serverPriv.kemXPriv, 0, ephX25519Pub, 0, xShared, 0)) {
                throw new IllegalArgumentException("x25519 agreement failed");
            }
            MLKEMExtractor extractor = new MLKEMExtractor(
                    new MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, serverPriv.kemMlPriv));
            byte[] mlShared = extractor.extractSecret(mlkemCt);
            return Wire.join(xShared, mlShared);
        } catch (Exception e) {
            throw new IllegalArgumentException("decapsulate failed", e);
        }
    }
}
