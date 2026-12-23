#include <minecraft:animation_sprite.glsl>

uniform sampler2D Sprite;

EAGLER_IN(vec2, texCoord0)

EAGLER_FRAG_OUT()

void main() {
    vec4 color = EAGLER_TEXTURE_2D_LOD(Sprite, texCoord0, float(MipMapLevel));
    EAGLER_FRAG_COLOR = color;
}
