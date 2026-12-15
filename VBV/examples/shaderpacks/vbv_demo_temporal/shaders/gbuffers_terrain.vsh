#version 130

varying vec2 texCoord;
varying vec2 lmCoord;
varying vec4 glColor;

void main() {
    texCoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    lmCoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    glColor = gl_Color;
    gl_Position = ftransform();
}
