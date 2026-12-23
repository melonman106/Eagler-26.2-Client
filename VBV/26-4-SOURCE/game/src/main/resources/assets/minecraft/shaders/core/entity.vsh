#if defined(PER_FACE_LIGHTING) || !defined(NO_CARDINAL_LIGHTING)
#include <minecraft:light.glsl>
#endif
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>

EAGLER_IN(0, vec3, Position)
EAGLER_IN(1, vec4, Color)
EAGLER_IN(2, vec2, UV0)
EAGLER_IN(3, ivec2, UV1)
EAGLER_IN(4, ivec2, UV2)
EAGLER_IN(5, vec3, Normal)

#if !defined(NO_OVERLAY) && !defined(OIT_ALPHA_ONLY)
uniform sampler2D Sampler1;
#endif

#if !defined(EMISSIVE) && !defined(OIT_ALPHA_ONLY)
uniform sampler2D Sampler2;
#endif

EAGLER_OUT(float, sphericalVertexDistance)
EAGLER_OUT(float, cylindricalVertexDistance)

#ifdef PER_FACE_LIGHTING
EAGLER_OUT(vec4, vertexPerFaceColorBack)
EAGLER_OUT(vec4, vertexPerFaceColorFront)
#else
EAGLER_OUT(vec4, vertexColor)
#endif

#ifndef EMISSIVE
EAGLER_OUT(vec4, lightMapColor)
#endif

#ifndef NO_OVERLAY
EAGLER_OUT(vec4, overlayColor)
#endif

EAGLER_OUT(vec2, texCoord0)
#ifdef GLINT
EAGLER_OUT(vec2, texCoordGlint)
#endif

void main() {
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(Position, 1.0);

    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);

#ifdef PER_FACE_LIGHTING
    vec2 light = minecraft_compute_light(Light0_Direction, Light1_Direction, Normal);
    vertexPerFaceColorBack = minecraft_mix_light_separate(-light, Color);
    vertexPerFaceColorFront = minecraft_mix_light_separate(light, Color);
#elif defined(NO_CARDINAL_LIGHTING)
    vertexColor = Color;
#else
    vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, Color);
#endif

#if !defined(EMISSIVE) && !defined(OIT_ALPHA_ONLY)
    lightMapColor = sample_lightmap(Sampler2, UV2);
#endif

#if !defined(NO_OVERLAY) && !defined(OIT_ALPHA_ONLY)
    overlayColor = texelFetch(Sampler1, UV1, 0);
#endif

    texCoord0 = UV0;

#ifdef APPLY_TEXTURE_MATRIX
    texCoord0 = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
#endif

#ifdef GLINT
    texCoordGlint = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
#endif
}
