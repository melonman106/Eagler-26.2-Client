package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security;

import java.security.InvalidAlgorithmParameterException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.AlgorithmParameterSpec;

import net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security.spec.TNamedParameterSpec;
import net.lax1dude.eaglercraft.v1_8.teavmcompat.support.crypto.MinecraftCrypto;

/**
 * java.security.KeyPairGenerator for the X25519 handshake used by 26.4.
 * RSA generation stays unavailable in the browser runtime.
 */
public class TKeyPairGenerator {

	private String algorithm;
	private SecureRandom random;

	protected TKeyPairGenerator(String algorithm) {
		this.algorithm = algorithm;
	}

	public static TKeyPairGenerator getInstance(String algorithm) throws NoSuchAlgorithmException {
		if ("XDH".equalsIgnoreCase(algorithm) || "X25519".equalsIgnoreCase(algorithm)) {
			return new TKeyPairGenerator("XDH");
		}
		throw new NoSuchAlgorithmException("no KeyPairGenerator support in the browser runtime: " + algorithm);
	}

	public String getAlgorithm() {
		return algorithm;
	}

	public void initialize(int keysize) {
		throw new UnsupportedOperationException("no numeric KeyPairGenerator support in the browser runtime");
	}

	public void initialize(int keysize, SecureRandom random) {
		throw new UnsupportedOperationException("no numeric KeyPairGenerator support in the browser runtime");
	}

	public void initialize(AlgorithmParameterSpec params) throws InvalidAlgorithmParameterException {
		if (params != null && !(params instanceof TNamedParameterSpec)) {
			throw new InvalidAlgorithmParameterException("unsupported browser key parameters");
		}
	}

	public void initialize(AlgorithmParameterSpec params, SecureRandom random) throws InvalidAlgorithmParameterException {
		initialize(params);
		this.random = random;
	}

	public TKeyPair generateKeyPair() {
		if (!"XDH".equals(algorithm)) {
			throw new UnsupportedOperationException("unsupported browser KeyPairGenerator algorithm: " + algorithm);
		}
		byte[] privateKey = new byte[32];
		if (random != null) {
			random.nextBytes(privateKey);
		} else {
			privateKey = MinecraftCrypto.randomBytes(32);
		}
		byte[] publicKey = MinecraftCrypto.x25519PublicKey(privateKey);
		return new TKeyPair(TKeyFactory.xdhPublicKey(publicKey), TKeyFactory.xdhPrivateKey(privateKey));
	}
}
