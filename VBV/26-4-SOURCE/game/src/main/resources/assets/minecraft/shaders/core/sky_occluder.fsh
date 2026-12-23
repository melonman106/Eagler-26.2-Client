#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>

layout(std140) uniform SkyOccluderInfo {
    float OcclusionStartAngle;
    float OcclusionEndAngle;
};

EAGLER_IN(vec3, viewDirection)

EAGLER_FRAG_OUT()

void main() {
    vec3 worldDirection = normalize(transpose(mat3(ModelViewMat)) * viewDirection);
    float fragmentAngle = degrees(asin(clamp(worldDirection.y, -1.0, 1.0)));
    float alpha = smoothstep(OcclusionStartAngle, OcclusionEndAngle, fragmentAngle);
    EAGLER_FRAG_COLOR = vec4(ColorModulator.rgb, alpha);
}
