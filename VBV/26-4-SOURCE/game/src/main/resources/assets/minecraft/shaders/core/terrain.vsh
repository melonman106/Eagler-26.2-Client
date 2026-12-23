#include <minecraft:fog.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>
#include <minecraft:terrainglobals.glsl>
#ifndef MULTIDRAW_TERRAIN
    #include <minecraft:chunksection.glsl>
#endif

#ifdef MULTIDRAW_TERRAIN
EAGLER_IN(0, ivec3, ChunkPosition)
EAGLER_IN(1, float, ChunkVisibility)
EAGLER_IN(2, ivec2, BufferStartOffsets)
#endif

#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler2;
#endif

uniform highp usampler2D TerrainVertexBuffer;

EAGLER_OUT(float, sphericalVertexDistance)
EAGLER_OUT(float, cylindricalVertexDistance)
EAGLER_OUT(vec4, vertexColor)
EAGLER_OUT(vec2, texCoord0)
EAGLER_OUT(float, chunkVisibility)

vec3 unpackPosition(int packed) {
    return vec3(float((packed & 0xFF) - 7), float(((packed >> 8) & 0xFF) - 7), float(((packed >> 16) & 0xFF) - 7)) / 15.0f;
}

// unpackUnorm4x8 intrinsic requires OpenGL 4.0+, this "should" be lowered down to same gpu instructions as unpackUnorm4x8
vec4 unpackUnorm(uint packed) {
    return vec4(float(packed & 0xFFu), float((packed >> 8u) & 0xFFu), float((packed >> 16u) & 0xFFu), float((packed >> 24u) & 0xFFu)) / 255.0f;
}

struct VertexData {
    vec3 position;
    vec4 color;
    vec2 UV0;
    vec2 UV2;
};

highp uvec4 eaglerTexelFetchBufferU(highp usampler2D tex, int index) {
    int w = textureSize(tex, 0).x;
    return texelFetch(tex, ivec2(index % w, index / w), 0);
}

VertexData decodeVertex(usampler2D vertexBuffer, ivec2 vertexBufferOffsets, int vertexID) {
    int faceID = vertexID >> 2; // gl_VertexIndex / 4
    int cornerID = vertexID & 3; // gl_VertexIndex % 4

    int startOffset = vertexBufferOffsets.x + faceID * PER_FACE_INCREMENT;

    uvec4 packedData1 = eaglerTexelFetchBufferU(vertexBuffer, startOffset);
    uvec4 packedData2 = eaglerTexelFetchBufferU(vertexBuffer, startOffset + 1);

    int posPacked = int(packedData1.x);
    uint colorPacked = packedData1.y;
    int bakedQuadIndex = int(packedData2.y);

    uint brightnessPacked = packedData1.z;
    uint brightnessShiftVal = 8u * uint(cornerID);
    uint brightnessUint = (brightnessPacked >> brightnessShiftVal) & 0xFFu;
    float brightness = float(brightnessUint) / 255.0;

    int lightCoordIndex = startOffset + 3 + (cornerID >> 1);
    uint lightCoord01 = packedData1.w;
    uint lightCoord23 = packedData2.r;
    uint lightCoordUint = ((cornerID >> 1) == 1) ? lightCoord23 : lightCoord01;

    uint shiftVal = 16u * (uint(cornerID) & 1u);
    lightCoordUint = (lightCoordUint >> shiftVal) & 0xFFFFu;
    vec2 UV2 = unpackUnorm(lightCoordUint).xy;

    int bakedQuadBufferIndex = vertexBufferOffsets.y + (bakedQuadIndex * PER_BAKED_FACE_INCREMENT) + cornerID * PER_BAKED_FACE_VERTEX_INCREMENT;
    vec4 bakedPackedData1 = uintBitsToFloat(eaglerTexelFetchBufferU(vertexBuffer, bakedQuadBufferIndex));
    float uv0V = uintBitsToFloat(eaglerTexelFetchBufferU(vertexBuffer, bakedQuadBufferIndex + 1).r);

    vec3 position = unpackPosition(posPacked) + vec3(bakedPackedData1.x, bakedPackedData1.y, bakedPackedData1.z);
    vec4 color = vec4(unpackUnorm(colorPacked).yzw * brightness, 1.0f) ;
    vec2 UV0 = vec2(bakedPackedData1.w, uv0V);

    return VertexData(position, color, UV0, UV2);
}

void main() {
    VertexData vertexData = decodeVertex(TerrainVertexBuffer, BufferStartOffsets, gl_VertexID);

    vec3 pos = vertexData.position + vec3(ChunkPosition - CameraBlockPos) + CameraOffset;
    EAGLER_VERT_POSITION = ProjMat * ModelViewMat * vec4(pos, 1.0);

    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    #ifndef OIT_ALPHA_ONLY
    vertexColor = vertexData.color * sample_lightmap(Sampler2, vertexData.UV2);
    #else
    vertexColor = vertexData.color;
    #endif
    texCoord0 = vertexData.UV0;

    const float chunkFullyVisibleRange = 16.0;
    float dist = length(pos);
    chunkVisibility = mix(1.0, ChunkVisibility, clamp((dist - chunkFullyVisibleRange) / chunkFullyVisibleRange, 0.0, 1.0));
}
