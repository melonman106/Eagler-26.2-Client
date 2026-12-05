#include "/lib/common.glsl"

varying vec2 texCoord;

#ifdef VERTEX_SHADER
void main() {
    gl_Position = ftransform();
    texCoord = gl_MultiTexCoord0.xy;
}
#endif

#ifdef FRAGMENT_SHADER
/* RENDERTARGETS: 0 */
void main() {
    vec3 color = texture2D(colortex0, texCoord).rgb;
    float depth = texture2D(depthtex0, texCoord).r;
    if (depth < 1.0) {
        vec3 n = texture2D(colortex1, texCoord).xyz * 2.0 - 1.0;
        vec2 lm = texture2D(colortex2, texCoord).xy;
        vec3 sunDir = normalize(sunPosition);

        #if SHADE_MODE == 0
            float light = 1;
        #elif SHADE_MODE == 1
            float light = 0.3 + 0.7 * max(dot(n, sunDir), 0.0) * dayLight;
        #else
            float light = mix(0.3, 1.0, max(dot(n, sunDir), 0.0) * dayLight) + 0.2 * n.y;
        #endif

        light = max(light, lm.x * 1.2);
        color *= light * mix(1.0, 0.5, rainStrength);

        float dist = length(viewPosition(texCoord, depth));
        float fog = saturate((dist * 0.01 - FOG_START) * fogStrength);
        color = mix(color, fogColor, fog);
    } else {
        color = mix(color, skyColor, 0.0);
    }
    gl_FragData[0] = vec4(color, 1.0);
}
#endif
