package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.YearMonth stub: Simple year-month value, for Via's bundled Gson java.time adapters. */
public final class TYearMonth {
	private final int year;
	private final int month;

	private TYearMonth(int year, int month) {
		this.year = year;
		this.month = month;
	}

	public static TYearMonth of(int year, int month) {
		return new TYearMonth(year, month);
	}

	public int getYear() {
		return year;
	}

	public int getMonthValue() {
		return month;
	}
}
