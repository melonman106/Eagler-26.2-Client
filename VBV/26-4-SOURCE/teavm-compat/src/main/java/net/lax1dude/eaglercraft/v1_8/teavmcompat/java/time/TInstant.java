package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.Instant stub: Simple immutable instant (epoch second + nano), for Via's message metadata and Gson's java.time adapters. */
public final class TInstant {
	private final long seconds;
	private final int nanos;

	private TInstant(long seconds, int nanos) {
		this.seconds = seconds;
		this.nanos = nanos;
	}

	public static TInstant ofEpochSecond(long epochSecond) {
		return new TInstant(epochSecond, 0);
	}

	public static TInstant ofEpochSecond(long epochSecond, long nanoAdjustment) {
		long seconds = epochSecond + Math.floorDiv(nanoAdjustment, 1000000000L);
		int nanos = (int) Math.floorMod(nanoAdjustment, 1000000000L);
		return new TInstant(seconds, nanos);
	}

	public static TInstant ofEpochMilli(long epochMilli) {
		return new TInstant(Math.floorDiv(epochMilli, 1000L), (int) Math.floorMod(epochMilli, 1000L) * 1000000);
	}

	public long getEpochSecond() {
		return seconds;
	}

	public int getNano() {
		return nanos;
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof TInstant i && i.seconds == seconds && i.nanos == nanos;
	}

	@Override
	public int hashCode() {
		return (int) (seconds ^ (seconds >>> 32)) * 31 + nanos;
	}

	@Override
	public String toString() {
		return seconds + "." + nanos + "s";
	}
}
