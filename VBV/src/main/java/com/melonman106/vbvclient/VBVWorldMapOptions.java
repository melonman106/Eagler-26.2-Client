package com.melonman106.vbvclient;

/**
 * The world map screen's own switches, named after the ones Xaero's World Map shows in its settings.
 *
 * <p>They are stored by {@link VBVConfigStore}, so the map opens the same way next time.</p>
 */
public final class VBVWorldMapOptions {
    /** Show the cursor coordinates above the map. */
    public static boolean coordinates = true;
    /** Show the zoom level below the map. */
    public static boolean zoomLabel = true;
    /** Draw faint chunk lines. Off by default, like Xaero's map. */
    public static boolean chunkGrid = false;
    /** Draw saved waypoints. */
    public static boolean waypoints = true;
    /** Draw waypoint names under their markers. */
    public static boolean waypointNames = true;
    /** Draw one horizontal cave layer instead of the surface. */
    public static boolean caveMode = false;
    /** The Y level cave mode draws; the map screen clamps it to the world height. */
    public static int caveLayer = 64;

    private VBVWorldMapOptions() {}

    public static void toggleCaveMode() { caveMode = !caveMode; }
    public static void toggleCoordinates() { coordinates = !coordinates; }
    public static void toggleZoomLabel() { zoomLabel = !zoomLabel; }
    public static void toggleChunkGrid() { chunkGrid = !chunkGrid; }
    public static void toggleWaypoints() { waypoints = !waypoints; }
    public static void toggleWaypointNames() { waypointNames = !waypointNames; }
}
