package net.lax1dude.eaglercraft.v1_8.teavmcompat.java.time;

/** Link-only java.time.ZoneId stub: Simple zone id wrapper, for Via's bundled Gson java.time adapters. */
public final class TZoneId {
	private final String id;

	private TZoneId(String id) {
		this.id = id;
	}

	public static TZoneId of(String id) {
		return new TZoneId(id);
	}

	public String getId() {
		return id;
	}

	public static TZoneId systemDefault() {
		return new TZoneId("UTC");
	}
}
