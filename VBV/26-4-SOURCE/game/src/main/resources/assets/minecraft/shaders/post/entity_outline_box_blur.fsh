layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform BlurConfig {
    vec2 BlurDir;
    float Radius;
};

uniform sampler2D InSampler;

EAGLER_IN(vec2, texCoord)

EAGLER_FRAG_OUT()

void main() {
    vec2 oneTexel = 1.0 / InSize;
    vec2 sampleStep = oneTexel * BlurDir;

    vec4 blurred = vec4(0.0);
    float radius = 2.0;
    for (float a = -radius + 0.5; a <= radius; a += 2.0) {
        blurred += EAGLER_TEXTURE_2D_LOD(InSampler, texCoord + sampleStep * a, 0.0);
    }
    blurred += EAGLER_TEXTURE_2D_LOD(InSampler, texCoord + sampleStep * radius, 0.0) / 2.0;
    EAGLER_FRAG_COLOR = vec4((blurred / (radius + 0.5)).rgb, blurred.a);
}
