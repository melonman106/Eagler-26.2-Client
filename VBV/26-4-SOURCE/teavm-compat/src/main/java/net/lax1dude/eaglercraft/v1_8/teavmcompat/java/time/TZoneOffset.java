package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.ZoneOffset stub: Simple zone offset wrapper, for Via's bundled Gson java.time adapters. */
public final class TZoneOffset {
	private final int totalSeconds;

	private TZoneOffset(int totalSeconds) {
		this.totalSeconds = totalSeconds;
	}

	public static TZoneOffset ofTotalSeconds(int totalSeconds) {
		return new TZoneOffset(totalSeconds);
	}

	public int getTotalSeconds() {
		return totalSeconds;
	}
}
