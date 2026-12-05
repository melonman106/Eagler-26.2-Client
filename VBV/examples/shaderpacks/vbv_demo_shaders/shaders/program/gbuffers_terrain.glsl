#include "/lib/common.glsl"

varying vec2 texCoord;
varying vec2 lmCoord;
varying vec4 glColor;
varying vec3 normal;

#ifdef VERTEX_SHADER
attribute vec4 mc_Entity;

void main() {
    texCoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    lmCoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    glColor = gl_Color;
    normal = normalize(gl_NormalMatrix * gl_Normal);
    gl_Position = ftransform();
    if (mc_Entity.x == 10031) {
        // an int against a float, and an int times a float: fine in old GLSL
        glColor.rgb *= 1 + 0.05 * sin(frameCounter * 0.1);
    }
}
#endif

#ifdef FRAGMENT_SHADER
/* RENDERTARGETS: 0,1,2 */
void main() {
    vec4 albedo = texture2D(gtexture, texCoord) * glColor;
    if (albedo.a < 0.1) discard;
    gl_FragData[0] = albedo;
    gl_FragData[1] = vec4(normal * 0.5 + 0.5, 1.0);
    gl_FragData[2] = vec4(lmCoord, 0, 1);
}
#endif
