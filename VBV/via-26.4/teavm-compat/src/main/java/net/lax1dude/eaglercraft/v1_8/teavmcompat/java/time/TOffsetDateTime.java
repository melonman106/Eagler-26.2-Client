package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.OffsetDateTime stub: Simple offset date-time value, for Via's bundled Gson java.time adapters. */
public final class TOffsetDateTime {
	private final TLocalDateTime dateTime;
	private final TZoneOffset offset;

	private TOffsetDateTime(TLocalDateTime dateTime, TZoneOffset offset) {
		this.dateTime = dateTime;
		this.offset = offset;
	}

	public static TOffsetDateTime of(TLocalDateTime dateTime, TZoneOffset offset) {
		return new TOffsetDateTime(dateTime, offset);
	}

	public TLocalDateTime toLocalDateTime() {
		return dateTime;
	}

	public TZoneOffset getOffset() {
		return offset;
	}
}
