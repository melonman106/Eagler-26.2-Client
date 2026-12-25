package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.OffsetTime stub: Simple offset time value, for Via's bundled Gson java.time adapters. */
public final class TOffsetTime {
	private final TLocalTime time;
	private final TZoneOffset offset;

	private TOffsetTime(TLocalTime time, TZoneOffset offset) {
		this.time = time;
		this.offset = offset;
	}

	public static TOffsetTime of(TLocalTime time, TZoneOffset offset) {
		return new TOffsetTime(time, offset);
	}

	public TLocalTime toLocalTime() {
		return time;
	}

	public TZoneOffset getOffset() {
		return offset;
	}
}
