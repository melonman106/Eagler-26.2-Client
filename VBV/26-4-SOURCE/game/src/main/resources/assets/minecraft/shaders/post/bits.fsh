uniform sampler2D InSampler;

EAGLER_IN(vec2, texCoord)

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform BitsConfig {
    float Resolution;
    float MosaicSize;
};

EAGLER_FRAG_OUT()

const float Saturation = 1.5;

void main() {
    vec2 mosaicInSize = InSize / MosaicSize;
    vec2 mosaicTexCoord = floor(texCoord * mosaicInSize) / mosaicInSize;

    vec4 baseTexel = EAGLER_TEXTURE_2D_LOD(InSampler, mosaicTexCoord, 0.0);

    vec3 quantizedTexel = floor(baseTexel.rgb * Resolution) / Resolution;
    float luma = dot(quantizedTexel, vec3(0.3, 0.59, 0.11));
    vec3 chroma = (quantizedTexel - luma) * Saturation;
    baseTexel.rgb = luma + chroma;
    baseTexel.a = 1.0;

    EAGLER_FRAG_COLOR = baseTexel;
}
