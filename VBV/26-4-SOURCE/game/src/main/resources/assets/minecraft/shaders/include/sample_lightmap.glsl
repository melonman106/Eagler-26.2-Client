#ifndef MINECRAFT_SAMPLE_LIGHTMAP_GLSL
#define MINECRAFT_SAMPLE_LIGHTMAP_GLSL

// This is used for lightmap stored in terrain vertex format which is in RG8_UNORM
vec4 sample_lightmap(sampler2D lightMap, vec2 uv) {
    return EAGLER_TEXTURE_2D_LOD(lightMap, clamp(uv + 0.5 / 16.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)), 0.0);
}

// This is used for lightmap stored anything other than terrain, which is in RG16_SINT
vec4 sample_lightmap(sampler2D lightMap, ivec2 uv) {
    return sample_lightmap(lightMap, (vec2(uv) / 255.0));
}

#endif
