package net.lax1dude.eaglercraft.v1_8.teavmcompat.inject;

/**
 * Donor for java.io.ByteArrayOutputStream (see plugin.JdkMethodInjector): the JDK 11+ writeBytes
 * methods ViaVersion's 5.13 codecs and key handling call (teavm-classlib 0.13 only offers write).
 */
public final class ByteArrayOutputStreamInject {

	/** Placeholder: the target already has write(byte[], int, int); never copied. */
	public void write(byte[] b, int off, int len) {
	}

	public void writeBytes(byte[] b) {
		write(b, 0, b.length);
	}

	public void writeBytes(byte[] b, int off, int len) {
		write(b, off, len);
	}

}
