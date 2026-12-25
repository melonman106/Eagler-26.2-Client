package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.Period stub: Simple period value, for Via's bundled Gson java.time adapters. */
public final class TPeriod {
	private final int years;
	private final int months;
	private final int days;

	private TPeriod(int years, int months, int days) {
		this.years = years;
		this.months = months;
		this.days = days;
	}

	public static TPeriod of(int years, int months, int days) {
		return new TPeriod(years, months, days);
	}

	public int getYears() {
		return years;
	}

	public int getMonths() {
		return months;
	}

	public int getDays() {
		return days;
	}
}
