#include <minecraft:oit.glsl>

uniform sampler2D InSampler;
uniform sampler2D InDepthSampler;

EAGLER_IN(vec2, texCoord)

#ifndef OIT_ALPHA_ONLY
EAGLER_FRAG_OUT()
#endif

vec4 calculateFinalColor(vec4 color, float deviceDepth) {
    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color, deviceDepth);
    #endif
    return color;
}

void main() {
    ivec2 pixelCoords = ivec2(gl_FragCoord.xy);
    vec4 color = texelFetch(InSampler, pixelCoords, 0);
    if (color.a <= 0.0) {
        discard;
    }

    color.rgb /= color.a;

    float cloudDepth = texelFetch(InDepthSampler, pixelCoords, 0).r;
    EAGLER_FRAG_DEPTH = cloudDepth;

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(cloudDepth, color.a);
    #else
    EAGLER_FRAG_COLOR = calculateFinalColor(color, cloudDepth);
    #endif
}
