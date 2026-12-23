#include <minecraft:fog.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

EAGLER_IN(float, sphericalVertexDistance)
EAGLER_IN(float, cylindricalVertexDistance)
EAGLER_IN(vec2, texCoord0)

EAGLER_FRAG_OUT()

void main() {
    vec4 color = EAGLER_TEXTURE_2D(Sampler0, texCoord0) * ColorModulator;
    if (color.a < 0.1) {
        discard;
    }
    float fade = (1.0 - total_fog_value(sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd)) * GlintAlpha;
    EAGLER_FRAG_COLOR = vec4(color.rgb * fade, color.a);
}
