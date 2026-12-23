#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>

EAGLER_IN(vec4, vertexColor)

#ifndef OIT_ALPHA_ONLY
EAGLER_FRAG_OUT()
#endif

vec4 calculateFinalColor(vec4 color) {
    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    #endif
    return color;
}

void main() {
    vec4 color = vertexColor;
    if (color.a == 0.0) {
        discard;
    }

    color *= ColorModulator;

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    EAGLER_FRAG_COLOR = calculateFinalColor(color);
    #endif
}
