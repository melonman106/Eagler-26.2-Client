package net.lax1dude.eaglercraft.v1_8.teavmcompat.javax.crypto;

import java.security.InvalidAlgorithmParameterException;
import java.security.NoSuchAlgorithmException;
import java.security.spec.AlgorithmParameterSpec;

import net.lax1dude.eaglercraft.v1_8.teavmcompat.javax.crypto.spec.THKDFParameterSpec;
import net.lax1dude.eaglercraft.v1_8.teavmcompat.javax.crypto.spec.TSecretKeySpec;
import net.lax1dude.eaglercraft.v1_8.teavmcompat.support.crypto.MinecraftCrypto;

/** javax.crypto.KDF — HKDF-SHA256 only. */
public class TKDF {
	private final String algorithm;

	protected TKDF(String algorithm) {
		this.algorithm = algorithm;
	}

	public static TKDF getInstance(String algorithm) throws NoSuchAlgorithmException {
		if ("HKDF-SHA256".equalsIgnoreCase(algorithm)) {
			return new TKDF(algorithm);
		}
		throw new NoSuchAlgorithmException("unsupported browser KDF: " + algorithm);
	}

	public String getAlgorithm() {
		return algorithm;
	}

	public TSecretKey deriveKey(String algName, AlgorithmParameterSpec spec)
			throws InvalidAlgorithmParameterException, NoSuchAlgorithmException {
		if (!(spec instanceof THKDFParameterSpec.ExtractThenExpand)) {
			throw new InvalidAlgorithmParameterException("unsupported browser KDF parameters");
		}
		THKDFParameterSpec.ExtractThenExpand expand = (THKDFParameterSpec.ExtractThenExpand) spec;
		byte[] key = MinecraftCrypto.hkdfSha256(expand.getIkm(), expand.getSalt(), expand.getInfo(), expand.getLength());
		return new TSecretKeySpec(key, algName);
	}
}
