uniform samplerCube Sampler0;

EAGLER_IN(vec3, texCoord0)

EAGLER_FRAG_OUT()

void main() {
    EAGLER_FRAG_COLOR = texture(Sampler0, texCoord0);
}
