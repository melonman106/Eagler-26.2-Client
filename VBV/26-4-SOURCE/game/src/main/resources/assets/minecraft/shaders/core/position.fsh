#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>

EAGLER_IN(float, sphericalVertexDistance)
EAGLER_IN(float, cylindricalVertexDistance)

EAGLER_FRAG_OUT()

void main() {
    EAGLER_FRAG_COLOR = apply_fog(ColorModulator, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
