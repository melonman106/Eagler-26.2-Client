uniform sampler2D InSampler;

layout(std140) uniform SamplerInfo {
    vec2 OutSize;
    vec2 InSize;
};

EAGLER_IN(vec2, texCoord)

EAGLER_FRAG_OUT()

void main(){
    vec2 oneTexel = 1.0 / InSize;

    vec4 center = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord, 0.0);
    vec4 left = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord - vec2(oneTexel.x, 0.0), 0.0);
    vec4 right = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord + vec2(oneTexel.x, 0.0), 0.0);
    vec4 up = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord - vec2(0.0, oneTexel.y), 0.0);
    vec4 down = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord + vec2(0.0, oneTexel.y), 0.0);
    float leftDiff  = abs(center.a - left.a);
    float rightDiff = abs(center.a - right.a);
    float upDiff    = abs(center.a - up.a);
    float downDiff  = abs(center.a - down.a);
    float total = clamp(leftDiff + rightDiff + upDiff + downDiff, 0.0, 1.0);
    vec3 outColor = center.rgb * center.a + left.rgb * left.a + right.rgb * right.a + up.rgb * up.a + down.rgb * down.a;
    EAGLER_FRAG_COLOR = vec4(outColor * 0.2, total);
}
