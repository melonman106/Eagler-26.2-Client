#ifndef MINECRAFT_OIT_ADD_TRANSMITTANCE_GLSL
#define MINECRAFT_OIT_ADD_TRANSMITTANCE_GLSL

layout(location = 0) out vec4 bins[OIT_TRANSMITTANCE_TARGET_COUNT];

void addTransmittance(float transmittance, float deviceDepth) {
    float absorbance = toAbsorbance(transmittance);

    float depthBinIndexF = normalizeDepth(deviceDepth) * float(OIT_NUMBER_OF_DEPTH_BINS - 1);
    int depthBinIndex = int(floor(depthBinIndexF));

    float absorbanceInThisBin = absorbance * (1.0 - fract(depthBinIndexF));

    vec4 binsOut[OIT_TRANSMITTANCE_TARGET_COUNT];
    for (int attachmentIndex = 0; attachmentIndex < OIT_TRANSMITTANCE_TARGET_COUNT; attachmentIndex++) {
        for (int i = 0; i < 4; i++) {
            int outputDepthBinIndex = attachmentIndex * 4 + i;
            binsOut[attachmentIndex][i] = outputDepthBinIndex > depthBinIndex
            ? absorbance
            : (outputDepthBinIndex == depthBinIndex ? absorbanceInThisBin : 0.0);
        }
    }
    bins[0] = binsOut[0];
    #if OIT_TRANSMITTANCE_TARGET_COUNT > 1
    bins[1] = binsOut[1];
    #endif
    #if OIT_TRANSMITTANCE_TARGET_COUNT > 2
    bins[2] = binsOut[2];
    #endif
    #if OIT_TRANSMITTANCE_TARGET_COUNT > 3
    bins[3] = binsOut[3];
    #endif
    #ifdef RENDERPEARL_EXPLICIT_DEPTH_INVARIANCE
    EAGLER_FRAG_DEPTH = deviceDepth;
    #endif
}

#endif
