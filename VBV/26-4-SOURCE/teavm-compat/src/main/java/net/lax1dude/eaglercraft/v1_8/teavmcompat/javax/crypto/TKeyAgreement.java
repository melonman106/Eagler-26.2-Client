package net.lax1dude.eaglercraft.v1_8.teavmcompat.javax.crypto;

import java.security.Key;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.AlgorithmParameterSpec;

import net.lax1dude.eaglercraft.v1_8.teavmcompat.support.crypto.MinecraftCrypto;

/** javax.crypto.KeyAgreement — X25519 only. */
public class TKeyAgreement {
	private byte[] privateKey;
	private byte[] peerPublicKey;

	protected TKeyAgreement() {}

	public static TKeyAgreement getInstance(String algorithm) throws NoSuchAlgorithmException {
		if ("XDH".equalsIgnoreCase(algorithm) || "X25519".equalsIgnoreCase(algorithm)) {
			return new TKeyAgreement();
		}
		throw new NoSuchAlgorithmException("unsupported browser KeyAgreement: " + algorithm);
	}

	public final void init(Key key) {
		if (key == null) {
			throw new NullPointerException("key");
		}
		this.privateKey = raw32(key.getEncoded());
	}

	public final void init(Key key, SecureRandom random) {
		init(key);
	}

	public final void init(Key key, AlgorithmParameterSpec params) {
		init(key);
	}

	public final void init(Key key, AlgorithmParameterSpec params, SecureRandom random) {
		init(key);
	}

	public final Key doPhase(Key key, boolean lastPhase) {
		if (key == null) {
			throw new NullPointerException("key");
		}
		this.peerPublicKey = raw32(key.getEncoded());
		return key;
	}

	public final byte[] generateSecret() {
		if (privateKey == null || peerPublicKey == null) {
			throw new IllegalStateException("KeyAgreement is not initialized");
		}
		return MinecraftCrypto.x25519SharedSecret(privateKey, peerPublicKey);
	}

	private static byte[] raw32(byte[] encoded) {
		if (encoded == null || encoded.length < 32) {
			throw new IllegalArgumentException("encoded XDH key is too short");
		}
		byte[] raw = new byte[32];
		System.arraycopy(encoded, encoded.length - 32, raw, 0, 32);
		return raw;
	}
}
