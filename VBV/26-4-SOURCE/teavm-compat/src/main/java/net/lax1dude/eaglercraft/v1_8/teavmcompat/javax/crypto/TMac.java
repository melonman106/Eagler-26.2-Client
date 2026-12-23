package net.lax1dude.eaglercraft.v1_8.teavmcompat.javax.crypto;

import java.nio.ByteBuffer;
import java.security.Key;
import java.security.NoSuchAlgorithmException;
import java.security.spec.AlgorithmParameterSpec;

import net.lax1dude.eaglercraft.v1_8.teavmcompat.support.crypto.MinecraftCrypto;

/** javax.crypto.Mac — HmacSHA256 only (26.4 login handshake). */
public class TMac {
	private final String algorithm;
	private byte[] key;
	private byte[] buffer = new byte[64];
	private int count;

	protected TMac(String algorithm) {
		this.algorithm = algorithm;
	}

	public static TMac getInstance(String algorithm) throws NoSuchAlgorithmException {
		if ("HmacSHA256".equalsIgnoreCase(algorithm)) {
			return new TMac(algorithm);
		}
		throw new NoSuchAlgorithmException("unsupported browser Mac: " + algorithm);
	}

	public final String getAlgorithm() {
		return algorithm;
	}

	public final int getMacLength() {
		return 32;
	}

	public final void init(Key key) {
		if (key == null) {
			throw new NullPointerException("key");
		}
		this.key = key.getEncoded();
		reset();
	}

	public final void init(Key key, AlgorithmParameterSpec params) {
		init(key);
	}

	public final void update(byte input) {
		if (count == buffer.length) {
			grow(1);
		}
		buffer[count++] = input;
	}

	public final void update(byte[] input) {
		update(input, 0, input.length);
	}

	public final void update(byte[] input, int offset, int length) {
		if (count + length > buffer.length) {
			grow(length);
		}
		System.arraycopy(input, offset, buffer, count, length);
		count += length;
	}

	public final void update(ByteBuffer input) {
		while (input.hasRemaining()) {
			update(input.get());
		}
	}

	public final byte[] doFinal() {
		if (key == null) {
			throw new IllegalStateException("Mac is not initialized");
		}
		byte[] data = new byte[count];
		System.arraycopy(buffer, 0, data, 0, count);
		reset();
		return MinecraftCrypto.hmacSha256(key, data);
	}

	public final void doFinal(byte[] output, int offset) {
		byte[] result = doFinal();
		System.arraycopy(result, 0, output, offset, result.length);
	}

	public final byte[] doFinal(byte[] input) {
		update(input);
		return doFinal();
	}

	public final void reset() {
		count = 0;
	}

	private void grow(int extra) {
		int needed = count + extra;
		int size = buffer.length;
		while (size < needed) {
			size <<= 1;
		}
		byte[] next = new byte[size];
		System.arraycopy(buffer, 0, next, 0, count);
		buffer = next;
	}
}
