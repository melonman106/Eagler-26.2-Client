uniform sampler2D InSampler;

EAGLER_IN(vec2, texCoord)

void main() {
    float depth = texelFetch(InSampler, ivec2(gl_FragCoord.xy), 0).r;

    if (depth == 0.0) {
        discard;
    }

    EAGLER_FRAG_DEPTH = depth;
}
