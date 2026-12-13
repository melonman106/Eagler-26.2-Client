#version 130

uniform sampler2D colortex0;
varying vec2 texCoord;

void main() {
    gl_FragColor = vec4(texture2D(colortex0, texCoord).rgb, 1.0);
}
