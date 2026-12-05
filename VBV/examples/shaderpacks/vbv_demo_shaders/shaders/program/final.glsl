#include "/lib/common.glsl"

varying vec2 texCoord;

#ifdef VERTEX_SHADER
void main() {
    gl_Position = ftransform();
    texCoord = gl_MultiTexCoord0.xy;
}
#endif

#ifdef FRAGMENT_SHADER
void main() {
    vec3 color = texture2D(colortex0, texCoord).rgb * BRIGHTNESS;

    #ifdef SEPIA
        float l = luma(color);
        color = mix(color, vec3(l * 1.1, l * 0.95, l * 0.75), 0.8);
    #endif

    #ifdef VIGNETTE
        vec2 d = texCoord - 0.5;
        color *= 1.0 - dot(d, d) * 0.9;
    #endif

    gl_FragColor = vec4(color, 1.0);
}
#endif
