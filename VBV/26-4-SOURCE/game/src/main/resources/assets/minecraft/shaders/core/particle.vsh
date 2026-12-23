#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>

EAGLER_IN(0, vec3, Position)
EAGLER_IN(1, vec2, UV0)
EAGLER_IN(2, vec4, Color)
EAGLER_IN(3, ivec2, UV2)

#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler2;
#endif

EAGLER_OUT(float, sphericalVertexDistance)
EAGLER_OUT(float, cylindricalVertexDistance)
EAGLER_OUT(vec2, texCoord0)
EAGLER_OUT(vec4, vertexColor)

void main() {
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(Position, 1.0);

    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    texCoord0 = UV0;
#ifndef OIT_ALPHA_ONLY
    vertexColor = Color * sample_lightmap(Sampler2, UV2);
#else
    vertexColor = Color;
#endif
}
