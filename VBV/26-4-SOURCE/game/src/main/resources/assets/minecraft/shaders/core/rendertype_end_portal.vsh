#include <minecraft:fog.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:dynamictransforms.glsl>

EAGLER_IN(0, vec3, Position)

EAGLER_OUT(vec4, texProj0)
EAGLER_OUT(float, sphericalVertexDistance)
EAGLER_OUT(float, cylindricalVertexDistance)

void main() {
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(Position, 1.0);

    texProj0 = projection_from_position(EAGLER_VERT_POSITION);
    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
}
