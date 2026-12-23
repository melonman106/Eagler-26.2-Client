package net.lax1dude.eaglercraft.v1_8.teavmcompat.jdk.internal.misc;

import java.lang.reflect.Field;

/**
 * jdk.internal.misc.Unsafe — link-only stub. getUnsafe() throws, which makes
 * JOML's MemUtilInternalUnsafe initialization fail and fall back to MemUtilNIO
 * (MemUtil.createInstance catches Throwable around the unsafe variants).
 */
public final class TUnsafe {
	private TUnsafe() {}

	public static TUnsafe getUnsafe() {
		throw new SecurityException("no jdk.internal.misc.Unsafe in the browser runtime");
	}

	public long objectFieldOffset(Class<?> c, String fieldName) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public long objectFieldOffset(Field f) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public long getLong(Object o, long offset) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public long getLongUnaligned(Object o, long offset) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public int getIntUnaligned(Object o, long offset) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public float getFloat(long address) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public float getFloat(Object o, long offset) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public double getDouble(long address) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public double getDouble(Object o, long offset) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public void putLong(Object o, long offset, long x) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public void putLongUnaligned(Object o, long offset, long x) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public void putIntUnaligned(Object o, long offset, int x) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public void putFloat(Object o, long offset, float x) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
	public void putDouble(Object o, long offset, double x) {
		throw new UnsupportedOperationException("no jdk.internal.misc.Unsafe in the browser runtime");
	}
}
