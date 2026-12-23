layout(location = 0) out float EAGLER_FRAG_COLOR;

void main() {
    EAGLER_FRAG_COLOR = gl_FragCoord.z;
}
