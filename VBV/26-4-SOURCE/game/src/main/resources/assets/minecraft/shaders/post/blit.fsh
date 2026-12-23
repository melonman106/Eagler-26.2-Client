uniform sampler2D InSampler;

layout(std140) uniform BlitConfig {
    vec4 ColorModulate;
};

EAGLER_IN(vec2, texCoord)

EAGLER_FRAG_OUT()

void main(){
    EAGLER_FRAG_COLOR = EAGLER_TEXTURE_2D_LOD(InSampler, texCoord, 0.0) * ColorModulate;
}
