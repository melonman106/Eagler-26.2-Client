package net.lax1dude.eaglercraft.v1_8.teavmcompat.inject;

import java.io.IOException;

/**
 * Donor for java.io.Reader: supplies Java 10+ readAllAsString() using the
 * Reader.read(char[],int,int) method the TeaVM classlib already implements.
 */
public final class ReaderInject {

	public int read(char[] cbuf, int off, int len) throws IOException {
		return -1;
	}

	public String readAllAsString() throws IOException {
		char[] buf = new char[8192];
		StringBuilder sb = new StringBuilder();
		int n;
		while ((n = read(buf, 0, buf.length)) != -1) {
			if (n > 0) {
				sb.append(buf, 0, n);
			}
		}
		return sb.toString();
	}

}
