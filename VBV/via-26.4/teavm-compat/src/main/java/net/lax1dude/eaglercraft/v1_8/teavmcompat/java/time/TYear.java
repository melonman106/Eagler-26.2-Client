package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.Year stub: Simple year value, for Via's bundled Gson java.time adapters. */
public final class TYear {
	private final int value;

	private TYear(int value) {
		this.value = value;
	}

	public static TYear of(int year) {
		return new TYear(year);
	}

	public int getValue() {
		return value;
	}
}
