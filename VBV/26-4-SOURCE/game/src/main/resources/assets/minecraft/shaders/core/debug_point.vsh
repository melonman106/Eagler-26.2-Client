#include <minecraft:globals.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

EAGLER_IN(0, vec3, Position)
EAGLER_IN(1, vec4, Color)
EAGLER_IN(2, float, LineWidth)

EAGLER_OUT(vec4, vertexColor)

void main() {
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(Position, 1.0);

    vertexColor = Color;
    gl_PointSize = LineWidth;
}
