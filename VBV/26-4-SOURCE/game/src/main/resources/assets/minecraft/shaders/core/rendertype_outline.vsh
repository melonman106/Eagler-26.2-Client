#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

EAGLER_IN(0, vec3, Position)
EAGLER_IN(1, vec4, Color)
EAGLER_IN(2, vec2, UV0)

EAGLER_OUT(vec4, vertexColor)
EAGLER_OUT(vec2, texCoord0)

void main() {
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(Position, 1.0);

    vertexColor = Color;
    texCoord0 = UV0;
}
