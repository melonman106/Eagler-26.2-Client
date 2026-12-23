#include <minecraft:fog.glsl>


EAGLER_IN(float, sphericalVertexDistance)
EAGLER_IN(float, cylindricalVertexDistance)
flat in vec4 vertexColor;

EAGLER_FRAG_OUT()

void main() {
    EAGLER_FRAG_COLOR = apply_fog(vertexColor, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
