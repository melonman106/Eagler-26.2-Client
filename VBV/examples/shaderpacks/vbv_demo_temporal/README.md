# VBV demo temporal

A very small OptiFine-format shader pack that exists to test one thing in the VBV shader pack runtime: what a pack is told about the
camera of the previous frame. Its `composite` program blends every frame with the one before it, the way temporal anti-aliasing
does, by looking each pixel up in last frame's picture (the `colortex2` history buffer, `const bool colortex2Clear = false;`) at the
place it was on the screen then. That place is worked out from `gbufferPreviousModelView`, `gbufferPreviousProjection` and
`previousCameraPosition`.

To make a wrong lookup easy to measure, the colour of the terrain is not its texture but a smooth pattern that depends only on where
the point is in the world: a right lookup finds the same colour again, a wrong one finds another point's.

With the right numbers the old picture follows the world when the camera moves; with this frame's camera in their place (which an
earlier version of the runtime handed over) the old picture stays where it was and smears over the new one. The test in
`VBV/test/shaderpack_runner/runner.js` ("check 7") moves the camera for a few frames, once with the real previous-frame numbers and
once with this frame's, and compares both with a frame that has no history.

It is not meant to look good, and it does not clamp the history to the neighbouring pixels (real packs do), so that a wrong lookup shows.

    SHADERPACK_DIR=VBV/examples/shaderpacks/vbv_demo_temporal SCENE_ARGS="--game --frames 1" bash VBV/test/run-shaderpack-scene.sh
