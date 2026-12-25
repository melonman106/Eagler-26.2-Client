package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.LocalTime stub: Simple local time value, for Via's bundled Gson java.time adapters. */
public final class TLocalTime {
	private final int hour;
	private final int minute;
	private final int second;
	private final int nano;

	private TLocalTime(int hour, int minute, int second, int nano) {
		this.hour = hour;
		this.minute = minute;
		this.second = second;
		this.nano = nano;
	}

	public static TLocalTime of(int hour, int minute, int second, int nano) {
		return new TLocalTime(hour, minute, second, nano);
	}

	public int getHour() {
		return hour;
	}

	public int getMinute() {
		return minute;
	}

	public int getSecond() {
		return second;
	}

	public int getNano() {
		return nano;
	}
}
