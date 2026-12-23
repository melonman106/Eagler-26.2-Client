#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>

uniform sampler2D Sampler0;

EAGLER_IN(float, sphericalVertexDistance)
EAGLER_IN(float, cylindricalVertexDistance)
EAGLER_IN(vec4, vertexColor)
EAGLER_IN(vec2, texCoord0)

#ifndef OIT_ALPHA_ONLY
EAGLER_FRAG_OUT()
#endif

vec4 calculateFinalColor(vec4 color) {
    color = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);

    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    #endif

    return color;
}

void main() {
    vec4 color = EAGLER_TEXTURE_2D(Sampler0, texCoord0) * vertexColor;
    if (color.a < 0.1) {
        discard;
    }
    #ifndef OIT_DEPTH_BOUNDS
    color = color * ColorModulator;
    #endif

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    EAGLER_FRAG_COLOR = calculateFinalColor(color);
    #endif
}
