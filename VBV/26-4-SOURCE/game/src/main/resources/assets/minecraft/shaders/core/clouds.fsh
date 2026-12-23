#include <minecraft:fog.glsl>

EAGLER_IN(float, vertexDistance)
EAGLER_IN(vec4, vertexColor)

EAGLER_FRAG_OUT()

void main() {
    vec4 color = vertexColor;
    color.a *= 1.0 - linear_fog_value(vertexDistance, 0.0, FogCloudsEnd);
    EAGLER_FRAG_COLOR = color;
}
