#include <minecraft:oit_common.glsl>

EAGLER_INPUT_ATTACHMENT(0, DepthBoundsSampler);

EAGLER_IN(vec2, texCoord)

EAGLER_FRAG_OUT()

void main() {
    vec4 depthBounds = texelFetch(DepthBoundsSampler, ivec2(gl_FragCoord.xy), 0);

    float closestBoundLinearDepthNegated = depthBounds.r;
    float furthestBoundLinearDepth = depthBounds.g;
    float closestBoundDeviceDepth = depthBounds.b;
    float opaqueOitDeviceDepth = depthBounds.a;

    float opaqueOitLinearDepth = deviceToLinearDepth(opaqueOitDeviceDepth);

    EAGLER_FRAG_COLOR = vec4(closestBoundLinearDepthNegated, min(furthestBoundLinearDepth, opaqueOitLinearDepth), closestBoundDeviceDepth, opaqueOitDeviceDepth);
    EAGLER_FRAG_DEPTH = opaqueOitDeviceDepth;
}
