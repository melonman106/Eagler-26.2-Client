EAGLER_INPUT_ATTACHMENT(0, DepthBoundsSampler);

EAGLER_IN(vec2, texCoord)

EAGLER_FRAG_OUT()

void main() {
    EAGLER_FRAG_COLOR = texelFetch(DepthBoundsSampler, ivec2(gl_FragCoord.xy), 0);
}
