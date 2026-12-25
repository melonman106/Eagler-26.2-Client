package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.Duration stub: Simple immutable duration (seconds + nano), for Via's bundled Gson java.time adapters. */
public final class TDuration {
	private final long seconds;
	private final int nanos;

	private TDuration(long seconds, int nanos) {
		this.seconds = seconds;
		this.nanos = nanos;
	}

	public static TDuration ofSeconds(long seconds) {
		return new TDuration(seconds, 0);
	}

	public static TDuration ofSeconds(long seconds, long nanoAdjustment) {
		long total = seconds + Math.floorDiv(nanoAdjustment, 1000000000L);
		int nanos = (int) Math.floorMod(nanoAdjustment, 1000000000L);
		return new TDuration(total, nanos);
	}

	public long getSeconds() {
		return seconds;
	}

	public int getNano() {
		return nanos;
	}
}
