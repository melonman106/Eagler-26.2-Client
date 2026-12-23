#include <minecraft:dynamictransforms.glsl>

EAGLER_IN(vec4, vertexColor)

EAGLER_FRAG_OUT()

void main() {
    vec4 color = vertexColor;
    if (color.a == 0.0) {
        discard;
    }
    EAGLER_FRAG_COLOR = color * ColorModulator;
}
