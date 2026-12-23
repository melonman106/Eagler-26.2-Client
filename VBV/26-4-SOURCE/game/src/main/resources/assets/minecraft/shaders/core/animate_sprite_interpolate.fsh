#include <minecraft:animation_sprite.glsl>

uniform sampler2D CurrentSprite;
uniform sampler2D NextSprite;

EAGLER_IN(float, fAnimationProgress)
EAGLER_IN(vec2, texCoord0)

EAGLER_FRAG_OUT()

void main() {
    vec4 currentColor = EAGLER_TEXTURE_2D_LOD(CurrentSprite, texCoord0, float(MipMapLevel));
    vec4 nextColor = EAGLER_TEXTURE_2D_LOD(NextSprite, texCoord0, float(MipMapLevel));
    EAGLER_FRAG_COLOR = mix(currentColor, nextColor, fAnimationProgress);
}
