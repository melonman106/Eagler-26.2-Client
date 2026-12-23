uniform sampler2D InSampler;

EAGLER_IN(vec2, texCoord)

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform ColorConfig {
    vec3 RedMatrix;
    vec3 GreenMatrix;
    vec3 BlueMatrix;
};

const vec3 Gray = vec3(0.3, 0.59, 0.11);
const float Saturation = 1.8;

EAGLER_FRAG_OUT()

void main() {
    vec2 oneTexel = 1.0 / InSize;
    vec4 InTexel = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord, 0.0);

    // Color Matrix
    float RedValue = dot(InTexel.rgb, RedMatrix);
    float GreenValue = dot(InTexel.rgb, GreenMatrix);
    float BlueValue = dot(InTexel.rgb, BlueMatrix);
    vec3 OutColor = vec3(RedValue, GreenValue, BlueValue);

    // Saturation
    float Luma = dot(OutColor, Gray);
    vec3 Chroma = OutColor - Luma;
    OutColor = (Chroma * Saturation) + Luma;

    EAGLER_FRAG_COLOR = vec4(OutColor, 1.0);
}
