#version 130

// The shadow settings the loader reads from the shader's own constants.
const int shadowMapResolution = 1024;
const float shadowDistance = 96.0;

uniform sampler2D colortex0;
uniform sampler2D depthtex0;
uniform sampler2D shadowtex0;
uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferModelViewInverse;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;
varying vec2 texCoord;

/* RENDERTARGETS: 0 */
void main() {
    vec3 color = texture2D(colortex0, texCoord).rgb;
    float depth = texture2D(depthtex0, texCoord).r;
    if (depth < 1.0) {
        vec4 view = gbufferProjectionInverse * vec4(vec3(texCoord, depth) * 2.0 - 1.0, 1.0);
        vec3 feet = (gbufferModelViewInverse * vec4(view.xyz / view.w, 1.0)).xyz;
        vec3 shadowPos = (shadowProjection * (shadowModelView * vec4(feet, 1.0))).xyz * 0.5 + 0.5;
        float lit = 1.0;
        if (all(greaterThan(shadowPos, vec3(0.0))) && all(lessThan(shadowPos, vec3(1.0)))) {
            float nearest = texture2D(shadowtex0, shadowPos.xy).r;
            if (nearest < shadowPos.z - 0.0008) lit = 0.35;
        }
        color *= lit;
    }
    gl_FragData[0] = vec4(color, 1.0);
}
