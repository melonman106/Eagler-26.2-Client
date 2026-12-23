#include <minecraft:oit.glsl>

EAGLER_INPUT_ATTACHMENT(0, DepthBoundsSampler);
EAGLER_INPUT_ATTACHMENT(1, AccumulateSampler);

EAGLER_IN(vec2, texCoord)

EAGLER_FRAG_OUT()

void main() {
    vec4 accumulatedColor = texelFetch(AccumulateSampler, ivec2(gl_FragCoord.xy), 0);

    float sampledTransmittance = sampleTransmittance(100000.0, 1.0);
    float coverage = 1.0 - (sampledTransmittance < OIT_FULLY_OPAQUE_TOTAL_TRANSMITTANCE ? 0.0 : sampledTransmittance);

    // Additive surfaces contribute colour but no coverage, so they only show up in rgb.
    // Discard pixels that have neither coverage nor additive light.
    if (coverage < 0.00001 && dot(accumulatedColor.rgb, vec3(1.0)) < 0.00001) {
        discard;
    }

    // Additive-only pixels have accumulatedColor.a ~ 0 (no coverage), so we skip the renormalization and let their
    // premultiplied light pass through untouched.
    float normalization = accumulatedColor.a > 0.00001 ? coverage / accumulatedColor.a : 1.0;
    EAGLER_FRAG_COLOR = vec4(accumulatedColor.rgb * normalization, coverage);

    float closestBoundDeviceDepth = texelFetch(DepthBoundsSampler, ivec2(gl_FragCoord.xy), 0).b;
    EAGLER_FRAG_DEPTH = closestBoundDeviceDepth;
}
