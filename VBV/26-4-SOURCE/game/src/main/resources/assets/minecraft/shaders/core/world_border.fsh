#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>

uniform sampler2D Sampler0;

EAGLER_IN(vec2, texCoord0)

#ifndef OIT_ALPHA_ONLY
EAGLER_FRAG_OUT()
#endif

vec4 calculateFinalColor(vec4 color) {
    color *= ColorModulator;
    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    #endif
    return color;
}

void main() {
    vec4 color = EAGLER_TEXTURE_2D(Sampler0, texCoord0);
    if (color.a == 0.0) {
        discard;
    }

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    EAGLER_FRAG_COLOR = calculateFinalColor(color);
    #endif
}
