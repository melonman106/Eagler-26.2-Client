#version 130

uniform sampler2D gtexture;
varying vec2 texCoord;
varying vec2 lmCoord;
varying vec4 glColor;
varying vec3 normal;

/* RENDERTARGETS: 0,1 */
void main() {
    vec4 albedo = texture2D(gtexture, texCoord) * glColor;
    if (albedo.a < 0.1) discard;
    gl_FragData[0] = albedo;
    gl_FragData[1] = vec4(normal * 0.5 + 0.5, 1.0);
}
