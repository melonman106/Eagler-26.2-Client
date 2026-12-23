uniform sampler2D InSampler;

EAGLER_IN(vec2, texCoord)

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

layout(std140) uniform InvertConfig {
    float InverseAmount;
};

EAGLER_FRAG_OUT()

void main(){
    vec2 sizeRatio = OutSize / InSize;

    vec4 diffuseColor = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord, 0.0);
    vec4 invertColor = 1.0 - diffuseColor;
    vec4 outColor = mix(diffuseColor, invertColor, InverseAmount);
    EAGLER_FRAG_COLOR = vec4(outColor.rgb, 1.0);
}
