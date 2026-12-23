#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>

EAGLER_IN(float, sphericalVertexDistance)
EAGLER_IN(float, cylindricalVertexDistance)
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
    vec4 color = vertexColor * ColorModulator * (1.0 - total_fog_value(sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd));
    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    EAGLER_FRAG_COLOR = calculateFinalColor(color);
    #endif
}
