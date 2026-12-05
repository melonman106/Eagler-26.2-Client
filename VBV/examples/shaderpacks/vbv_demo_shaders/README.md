# VBV demo shaders

A tiny shader pack written for this project, in the OptiFine style (`shaders/` folder, `#include`, options in comments,
`world0/` wrappers, `RENDERTARGETS` comments, the old `gl_Vertex` / `texture2D` / `gl_FragData` names). It is not a
copy or a port of any other pack; it is here so the shader pack code can be tested without needing a large pack.

It does simple things: terrain is drawn into three buffers (colour, normal, light map), `composite` lights it from the sun
and fogs it, `final` adds a vignette, brightness and an optional sepia tone. Options: BRIGHTNESS, FOG_START, VIGNETTE,
SEPIA, SHADE_MODE.

It also uses on purpose several things that older desktop GLSL allows and WebGL2 does not (int mixed with float,
initial values on uniforms, global variables set from uniforms), so that the translator has something to do:
`VBV/test/run-shaderpack-gl-check.sh` translates it and compiles every program in a headless browser.

To try it in the game once the shader menu exists: zip the `shaders` folder (the zip must contain `shaders/` at the top).
