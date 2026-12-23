#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

EAGLER_IN(0, vec3, Position)
EAGLER_IN(1, vec2, UV0)

EAGLER_OUT(vec2, texCoord0)

void main() {
    vec3 pos = Position + ModelOffset;
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(pos, 1.0);

    texCoord0 = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
}
