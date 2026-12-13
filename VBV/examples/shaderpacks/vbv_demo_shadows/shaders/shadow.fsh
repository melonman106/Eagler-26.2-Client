#version 130

uniform sampler2D gtexture;
varying vec2 texCoord;

void main() {
    if (texture2D(gtexture, texCoord).a < 0.1) discard;
    gl_FragData[0] = vec4(1.0);
}
