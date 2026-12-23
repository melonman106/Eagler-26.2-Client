package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.util;

/** Link-only java.util.SplittableRandom stub (netty probes it reflectively). */
public class TSplittableRandom {
	private long state;
	public TSplittableRandom() {
		this(System.nanoTime());
	}
	public TSplittableRandom(long seed) {
		this.state = seed;
	}
	public void nextBytes(byte[] bytes) {
		for (int i = 0; i < bytes.length; ++i) {
			state ^= state << 13;
			state ^= state >>> 7;
			state ^= state << 17;
			bytes[i] = (byte) state;
		}
	}
	public long nextLong() {
		state ^= state << 13;
		state ^= state >>> 7;
		state ^= state << 17;
		return state;
	}
}
