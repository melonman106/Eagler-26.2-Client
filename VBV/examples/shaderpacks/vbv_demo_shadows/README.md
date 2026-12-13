# VBV demo shadows

A very small OptiFine-format shader pack that exists to exercise the shadow pass of the VBV shader pack runtime (it is not meant to
look good). The scene is drawn flat, then the composite program looks every pixel up in the shadow map and darkens what the sun
cannot see.

What it uses: a `shadow` program (position and texture only), `shadowtex0` and the `shadowModelView` / `shadowProjection`
matrices in the composite program, the shadow settings written as `const` declarations (`shadowMapResolution`, `shadowDistance`),
and a `gbuffers_skybasic` program that works the sky colour out from the direction each pixel looks in (the way Complementary does),
to exercise the pack's own sky.

Zip the `shaders` folder (the zip must have `shaders/` at its top) and choose it in Options > Modded Settings > Shader Packs...
`VBV/test/run-shaderpack-scene.sh` does that itself when given `SHADERPACK_DIR`:

    SHADERPACK_DIR=VBV/examples/shaderpacks/vbv_demo_shadows SCENE_ARGS="--game" bash VBV/test/run-shaderpack-scene.sh
