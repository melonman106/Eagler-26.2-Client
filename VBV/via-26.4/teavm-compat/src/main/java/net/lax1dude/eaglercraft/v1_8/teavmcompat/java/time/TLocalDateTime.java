package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.LocalDateTime stub: Simple local date-time value, for Via's bundled Gson java.time adapters. */
public final class TLocalDateTime {
	private final TLocalDate date;
	private final TLocalTime time;

	private TLocalDateTime(TLocalDate date, TLocalTime time) {
		this.date = date;
		this.time = time;
	}

	public static TLocalDateTime of(TLocalDate date, TLocalTime time) {
		return new TLocalDateTime(date, time);
	}

	public TLocalDate toLocalDate() {
		return date;
	}

	public TLocalTime toLocalTime() {
		return time;
	}
}
