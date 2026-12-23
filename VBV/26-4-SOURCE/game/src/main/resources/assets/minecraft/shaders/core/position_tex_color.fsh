#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

EAGLER_IN(vec2, texCoord0)
EAGLER_IN(vec4, vertexColor)

EAGLER_FRAG_OUT()

void main() {
    vec4 color = EAGLER_TEXTURE_2D(Sampler0, texCoord0) * vertexColor;
    if (color.a == 0.0) {
        discard;
    }
    EAGLER_FRAG_COLOR = color * ColorModulator;
}
