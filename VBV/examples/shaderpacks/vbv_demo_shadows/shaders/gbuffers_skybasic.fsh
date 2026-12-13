#version 130

// The sky is worked out from the direction each pixel looks in, the way most packs do it: a pale horizon turning into the sky colour
// the game gives, going up.
uniform mat4 gbufferProjectionInverse;
uniform float viewWidth;
uniform float viewHeight;
uniform vec3 upPosition;
varying vec4 glColor;

/* RENDERTARGETS: 0 */
void main() {
    vec4 screenPos = vec4(gl_FragCoord.xy / vec2(viewWidth, viewHeight), gl_FragCoord.z, 1.0);
    vec4 viewPos = gbufferProjectionInverse * (screenPos * 2.0 - 1.0);
    vec3 direction = normalize(viewPos.xyz / viewPos.w);
    float up = clamp(dot(direction, normalize(upPosition)), 0.0, 1.0);
    vec3 horizon = vec3(0.92, 0.93, 0.98);
    gl_FragData[0] = vec4(mix(horizon, glColor.rgb, smoothstep(0.0, 0.25, up)), 1.0);
}
