#!/usr/bin/env python3
"""Install the client-side time and weather hooks into the pinned workspace.

VBVClientTimeWeather keeps a local overworld clock offset and local rain/thunder levels. These two
client-only hooks feed those values to the clock timelines, sky, fog, particles and weather renderer.
No server code and no command path is changed.
"""
from pathlib import Path
import sys

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")
ROOT = Path(sys.argv[1]).resolve()
GAME = ROOT / "game" / "src" / "main" / "java"
IS_26_4 = (GAME / "com" / "mojang" / "renderpearl").is_dir()

EDITS = [
    (
        "net/minecraft/client/ClientClockManager.java",
        "clock display",
        "// VBV_TIME_WEATHER_CLOCK",
        "   @Override\n"
        "   public long getTotalTicks(final Holder<WorldClock> definition) {\n"
        "      return this.getInstance(definition).totalTicks;\n"
        "   }\n",
        "   @Override\n"
        "   public long getTotalTicks(final Holder<WorldClock> definition) {\n"
        "      // VBV_TIME_WEATHER_CLOCK: a client-only time change shifts the overworld clock without asking the server.\n"
        "      return com.melonman106.vbvclient.VBVClientTimeWeather.adjustClockTicks(definition, this.getInstance(definition).totalTicks);\n"
        "   }\n",
    ),
    (
        "net/minecraft/client/multiplayer/ClientLevel.java",
        "weather levels",
        "// VBV_TIME_WEATHER_WEATHER",
        "   public ClientClockManager clockManager() {\n"
        "      return this.connection.clockManager();\n"
        "   }\n",
        "   public ClientClockManager clockManager() {\n"
        "      return this.connection.clockManager();\n"
        "   }\n"
        "\n"
        "   // VBV_TIME_WEATHER_WEATHER: client-only rain and thunder overrides; the server is never asked.\n"
        "   @Override\n"
        "   public float getRainLevel(final float a) {\n"
        "      return com.melonman106.vbvclient.VBVClientTimeWeather.rainLevel(this, super.getRainLevel(a));\n"
        "   }\n"
        "\n"
        "   @Override\n"
        "   public float getThunderLevel(final float a) {\n"
        "      return com.melonman106.vbvclient.VBVClientTimeWeather.thunderLevel(this, super.getThunderLevel(a));\n"
        "   }\n",
    ),
    (
        "net/minecraft/client/multiplayer/ClientPacketListener.java",
        "connection start",
        "// VBV_TIME_WEATHER_CONNECTION",
        "      this.clockManager = new ClientClockManager();\n",
        "      this.clockManager = new ClientClockManager();\n"
        "      // VBV_TIME_WEATHER_CONNECTION: each new world or server starts with the real server time and weather.\n"
        "      com.melonman106.vbvclient.VBVClientTimeWeather.onConnectionOpened();\n",
    ),
]

if IS_26_4:
    # 26.4.1: the clock manager has no getTotalTicks(Holder) method any more. Every reader asks
    # ClockInstance.totalTicks() instead, so the local overworld offset is applied there. The
    # instance learns its clock through its constructor, wired in getInstance.
    EDITS = [
        (
            "net/minecraft/client/ClientClockManager.java",
            "clock display",
            "// VBV_TIME_WEATHER_CLOCK",
            "      return this.clocks.computeIfAbsent(definition, var0 -> new ClientClockManager.ClientClockInstance());\n",
            "      // VBV_TIME_WEATHER_CLOCK: remember which clock each instance belongs to.\n"
            "      return this.clocks.computeIfAbsent(definition, var0 -> new ClientClockManager.ClientClockInstance(definition));\n",
        ),
        (
            "net/minecraft/client/ClientClockManager.java",
            "clock instance constructor",
            "// VBV_TIME_WEATHER_CLOCK_FIELD",
            "   public static class ClientClockInstance implements ClockInstance {\n"
            "      private long totalTicks;\n",
            "   public static class ClientClockInstance implements ClockInstance {\n"
            "      // VBV_TIME_WEATHER_CLOCK_FIELD: the clock this instance belongs to (used by the local time offset).\n"
            "      private final Holder<WorldClock> vbvClock;\n"
            "      private long totalTicks;\n"
            "\n"
            "      ClientClockInstance(final Holder<WorldClock> vbvClock) {\n"
            "         this.vbvClock = vbvClock;\n"
            "      }\n",
        ),
        (
            "net/minecraft/client/ClientClockManager.java",
            "clock total ticks",
            "// VBV_TIME_WEATHER_CLOCK_TICKS",
            "      @Override\n"
            "      public long totalTicks() {\n"
            "         return this.totalTicks;\n"
            "      }\n",
            "      @Override\n"
            "      public long totalTicks() {\n"
            "         // VBV_TIME_WEATHER_CLOCK_TICKS: a client-only time change shifts the overworld clock without asking the server.\n"
            "         return com.melonman106.vbvclient.VBVClientTimeWeather.adjustClockTicks(this.vbvClock, this.totalTicks);\n"
            "      }\n",
        ),
        (
            "net/minecraft/client/multiplayer/ClientLevel.java",
            "weather levels",
            "// VBV_TIME_WEATHER_WEATHER",
            "   public ClientClockManager clockManager() {\n"
            "      return this.connection.clockManager();\n"
            "   }\n",
            "   public ClientClockManager clockManager() {\n"
            "      return this.connection.clockManager();\n"
            "   }\n"
            "\n"
            "   // VBV_TIME_WEATHER_WEATHER: client-only rain and thunder overrides; the server is never asked.\n"
            "   @Override\n"
            "   public float getRainLevel(final float a) {\n"
            "      return com.melonman106.vbvclient.VBVClientTimeWeather.rainLevel(this, super.getRainLevel(a));\n"
            "   }\n"
            "\n"
            "   @Override\n"
            "   public float getThunderLevel(final float a) {\n"
            "      return com.melonman106.vbvclient.VBVClientTimeWeather.thunderLevel(this, super.getThunderLevel(a));\n"
            "   }\n",
        ),
        (
            "net/minecraft/client/multiplayer/ClientPacketListener.java",
            "connection start",
            "// VBV_TIME_WEATHER_CONNECTION",
            "      this.clockManager = new ClientClockManager();\n",
            "      this.clockManager = new ClientClockManager();\n"
            "      // VBV_TIME_WEATHER_CONNECTION: each new world or server starts with the real server time and weather.\n"
            "      com.melonman106.vbvclient.VBVClientTimeWeather.onConnectionOpened();\n",
        ),
    ]

for rel, label, marker, anchor, replacement in EDITS:
    path = GAME / rel
    if not path.is_file():
        raise SystemExit(f"::error::Time/weather hook target is missing: {rel}")
    text = path.read_text(encoding="utf-8")
    if marker in text:
        continue
    count = text.count(anchor)
    if count != 1:
        raise SystemExit(
            f"::error::Time/weather hook '{label}' anchor matched {count} time(s) in {rel}; expected exactly 1"
        )
    path.write_text(text.replace(anchor, replacement, 1), encoding="utf-8")

print("[VBV Time & Weather] client clock and weather hooks verified")
