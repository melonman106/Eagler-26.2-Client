#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>

EAGLER_IN(0, vec3, Position)
EAGLER_IN(1, vec4, Color)
EAGLER_IN(2, ivec2, UV2)

uniform sampler2D Sampler2;

EAGLER_OUT(float, sphericalVertexDistance)
EAGLER_OUT(float, cylindricalVertexDistance)
flat out vec4 vertexColor;

void main() {
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(Position, 1.0);

    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    vertexColor = Color * ColorModulator * sample_lightmap(Sampler2, UV2);
}
