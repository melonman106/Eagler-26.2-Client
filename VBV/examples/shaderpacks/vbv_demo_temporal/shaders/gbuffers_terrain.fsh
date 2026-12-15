#version 130

uniform sampler2D gtexture;
varying vec2 texCoord;
varying vec2 lmCoord;
varying vec4 glColor;

/* RENDERTARGETS: 0 */
void main() {
    vec4 albedo = texture2D(gtexture, texCoord) * glColor;
    if (albedo.a < 0.1) discard;
    albedo.rgb *= 0.4 + 0.6 * lmCoord.y;
    gl_FragData[0] = albedo;
}
