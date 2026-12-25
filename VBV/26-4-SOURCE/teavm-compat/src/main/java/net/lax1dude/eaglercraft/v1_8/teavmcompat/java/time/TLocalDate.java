package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.LocalDate stub: Simple local date value, for Via's bundled Gson java.time adapters. */
public final class TLocalDate {
	private final int year;
	private final int month;
	private final int day;

	private TLocalDate(int year, int month, int day) {
		this.year = year;
		this.month = month;
		this.day = day;
	}

	public static TLocalDate of(int year, int month, int day) {
		return new TLocalDate(year, month, day);
	}

	public int getYear() {
		return year;
	}

	public int getMonthValue() {
		return month;
	}

	public int getDayOfMonth() {
		return day;
	}
}
