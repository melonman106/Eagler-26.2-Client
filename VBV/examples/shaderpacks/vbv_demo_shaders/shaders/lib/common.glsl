#include "/lib/options.glsl"

// Uniforms the loader fills in.
uniform int worldTime;
uniform int frameCounter;
uniform float rainStrength;
uniform float viewWidth;
uniform float viewHeight;
uniform vec3 sunPosition;
uniform vec3 fogColor;
uniform vec3 skyColor;
uniform mat4 gbufferProjectionInverse;
uniform sampler2D gtexture;
uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D depthtex0;

// A uniform with an initial value (desktop GLSL allows it, WebGL2 does not).
uniform float fogStrength = 1.0;

// Globals set from uniforms (WebGL2 wants constants here).
float timeAngle = worldTime / 24000.0;
float dayLight = clamp(sin(timeAngle * 6.2831853) * 0.5 + 0.5, 0.0, 1.0);

const float PI = 3.14159265359;
#define saturate(x) clamp(x, 0.0, 1.0)

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

vec3 viewPosition(vec2 uv, float depth) {
    vec4 p = gbufferProjectionInverse * vec4(vec3(uv, depth) * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}
