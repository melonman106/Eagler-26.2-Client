uniform sampler2D InSampler;
uniform sampler2D BlurSampler;

EAGLER_IN(vec2, texCoord)
EAGLER_IN(vec2, scaledCoord)

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform SpiderConfig {
    vec4 Scissor;
    vec4 Vignette;
};

EAGLER_FRAG_OUT()

void main() {
    vec4 ScaledTexel = EAGLER_TEXTURE_2D_LOD(InSampler, scaledCoord, 0.0);
    vec4 BlurTexel = EAGLER_TEXTURE_2D_LOD(BlurSampler, texCoord, 0.0);
    vec4 OutTexel = ScaledTexel;

    // -- Alpha Clipping --
    if (scaledCoord.x < Scissor.x) OutTexel = BlurTexel;
    if (scaledCoord.y < Scissor.y) OutTexel = BlurTexel;
    if (scaledCoord.x > Scissor.z) OutTexel = BlurTexel;
    if (scaledCoord.y > Scissor.w) OutTexel = BlurTexel;

    clamp(scaledCoord, 0.0, 1.0);

    if (scaledCoord.x < Vignette.x) OutTexel = mix(BlurTexel, OutTexel, (Scissor.x - scaledCoord.x) / (Scissor.x - Vignette.x));
    if (scaledCoord.y < Vignette.y) OutTexel = mix(BlurTexel, OutTexel, (Scissor.y - scaledCoord.y) / (Scissor.y - Vignette.y));
    if (scaledCoord.x > Vignette.z) OutTexel = mix(BlurTexel, OutTexel, (Scissor.z - scaledCoord.x) / (Scissor.z - Vignette.z));
    if (scaledCoord.y > Vignette.w) OutTexel = mix(BlurTexel, OutTexel, (Scissor.w - scaledCoord.y) / (Scissor.w - Vignette.w));
    EAGLER_FRAG_COLOR = vec4(OutTexel.rgb, 1.0);
}
