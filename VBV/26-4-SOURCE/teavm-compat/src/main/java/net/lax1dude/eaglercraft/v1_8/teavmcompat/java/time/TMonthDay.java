package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.MonthDay stub: Simple month-day value, for Via's bundled Gson java.time adapters. */
public final class TMonthDay {
	private final int month;
	private final int day;

	private TMonthDay(int month, int day) {
		this.month = month;
		this.day = day;
	}

	public static TMonthDay of(int month, int day) {
		return new TMonthDay(month, day);
	}

	public int getMonthValue() {
		return month;
	}

	public int getDayOfMonth() {
		return day;
	}
}
