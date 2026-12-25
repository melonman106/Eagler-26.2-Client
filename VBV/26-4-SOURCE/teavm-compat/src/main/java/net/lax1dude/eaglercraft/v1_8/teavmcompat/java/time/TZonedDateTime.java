package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.ZonedDateTime stub: Simple zoned date-time value, for Via's bundled Gson java.time adapters. */
public final class TZonedDateTime {
	private final TLocalDateTime dateTime;
	private final TZoneOffset offset;
	private final TZoneId zone;

	private TZonedDateTime(TLocalDateTime dateTime, TZoneOffset offset, TZoneId zone) {
		this.dateTime = dateTime;
		this.offset = offset;
		this.zone = zone;
	}

	public static TZonedDateTime of(TLocalDateTime dateTime, TZoneOffset offset, TZoneId zone) {
		return new TZonedDateTime(dateTime, offset, zone);
	}

	public static TZonedDateTime ofInstant(TLocalDateTime dateTime, TZoneOffset offset, TZoneId zone) {
		return new TZonedDateTime(dateTime, offset, zone);
	}

	public TLocalDateTime toLocalDateTime() {
		return dateTime;
	}

	public TZoneOffset getOffset() {
		return offset;
	}

	public TZoneId getZone() {
		return zone;
	}
}
