package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security;

import java.security.NoSuchAlgorithmException;

import net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security.spec.TKeySpec;
import net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security.spec.TNamedParameterSpec;
import net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security.spec.TPKCS8EncodedKeySpec;
import net.lax1dude.eaglercraft.v1_8.teavmcompat.java.security.spec.TX509EncodedKeySpec;

/**
 * Minimal RSA/XDH KeyFactory used by the Minecraft login protocol.
 */
public class TKeyFactory {

	private static final byte[] XDH_X509_PREFIX = {
		0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x03, 0x21, 0x00
	};
	private static final byte[] XDH_PKCS8_PREFIX = {
		0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x04, 0x22, 0x04, 0x20
	};

	private final String algorithm;

	protected TKeyFactory() {
		this.algorithm = "RSA";
	}

	private TKeyFactory(String algorithm) {
		this.algorithm = algorithm;
	}

	public static TKeyFactory getInstance(String algorithm) throws NoSuchAlgorithmException {
		if ("RSA".equalsIgnoreCase(algorithm)) {
			return new TKeyFactory("RSA");
		}
		if ("XDH".equalsIgnoreCase(algorithm) || "X25519".equalsIgnoreCase(algorithm)) {
			return new TKeyFactory("XDH");
		}
		throw new NoSuchAlgorithmException("unsupported browser KeyFactory: " + algorithm);
	}

	public final String getAlgorithm() {
		return algorithm;
	}

	public final TPublicKey generatePublic(TKeySpec keySpec) {
		if ("RSA".equals(algorithm)) {
			if (!(keySpec instanceof TX509EncodedKeySpec)) {
				throw new IllegalArgumentException("RSA public keys must use X509EncodedKeySpec");
			}
			return new EncodedPublicKey(algorithm, ((TX509EncodedKeySpec) keySpec).getEncoded());
		}
		if ("XDH".equals(algorithm)) {
			if (!(keySpec instanceof TX509EncodedKeySpec)) {
				throw new IllegalArgumentException("XDH public keys must use X509EncodedKeySpec");
			}
			return new XdhPublicKey(raw32(((TX509EncodedKeySpec) keySpec).getEncoded()));
		}
		throw new UnsupportedOperationException("unsupported browser KeyFactory algorithm: " + algorithm);
	}

	public final TPrivateKey generatePrivate(TKeySpec keySpec) {
		if ("XDH".equals(algorithm)) {
			if (!(keySpec instanceof TPKCS8EncodedKeySpec)) {
				throw new IllegalArgumentException("XDH private keys must use PKCS8EncodedKeySpec");
			}
			return new XdhPrivateKey(raw32(((TPKCS8EncodedKeySpec) keySpec).getEncoded()));
		}
		throw new UnsupportedOperationException("no KeyFactory support in the browser runtime");
	}

	public static TPublicKey xdhPublicKey(byte[] rawKey) {
		return new XdhPublicKey(rawKey.clone());
	}

	public static TPrivateKey xdhPrivateKey(byte[] rawKey) {
		return new XdhPrivateKey(rawKey.clone());
	}

	private static byte[] raw32(byte[] encoded) {
		if (encoded == null || encoded.length < 32) {
			throw new IllegalArgumentException("encoded XDH key is too short");
		}
		byte[] raw = new byte[32];
		System.arraycopy(encoded, encoded.length - 32, raw, 0, 32);
		return raw;
	}

	private static final class EncodedPublicKey implements TPublicKey {
		private final String algorithm;
		private final byte[] encoded;

		private EncodedPublicKey(String algorithm, byte[] encoded) {
			this.algorithm = algorithm;
			this.encoded = encoded.clone();
		}

		public String getAlgorithm() { return algorithm; }
		public String getFormat() { return "X.509"; }
		public byte[] getEncoded() { return encoded.clone(); }
		public java.security.spec.AlgorithmParameterSpec getParams() { return null; }
	}

	private static final class XdhPublicKey implements TPublicKey {
		private final byte[] raw;

		private XdhPublicKey(byte[] raw) {
			this.raw = raw;
		}

		public String getAlgorithm() { return "XDH"; }
		public String getFormat() { return "X.509"; }
		public byte[] getEncoded() {
			byte[] out = new byte[XDH_X509_PREFIX.length + raw.length];
			System.arraycopy(XDH_X509_PREFIX, 0, out, 0, XDH_X509_PREFIX.length);
			System.arraycopy(raw, 0, out, XDH_X509_PREFIX.length, raw.length);
			return out;
		}
		public java.security.spec.AlgorithmParameterSpec getParams() {
			return TNamedParameterSpec.X25519;
		}
	}

	private static final class XdhPrivateKey implements TPrivateKey {
		private final byte[] raw;

		private XdhPrivateKey(byte[] raw) {
			this.raw = raw;
		}

		public String getAlgorithm() { return "XDH"; }
		public String getFormat() { return "PKCS#8"; }
		public byte[] getEncoded() {
			byte[] out = new byte[XDH_PKCS8_PREFIX.length + raw.length];
			System.arraycopy(XDH_PKCS8_PREFIX, 0, out, 0, XDH_PKCS8_PREFIX.length);
			System.arraycopy(raw, 0, out, XDH_PKCS8_PREFIX.length, raw.length);
			return out;
		}
	}
}
