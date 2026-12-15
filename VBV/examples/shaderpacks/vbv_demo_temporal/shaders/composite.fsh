#version 130

// Blends each frame with the one before it, the way temporal anti-aliasing does: every pixel is looked up in last frame's picture at
// the place it was on the screen then. That place comes from the camera of the last frame (gbufferPreviousModelView,
// gbufferPreviousProjection, previousCameraPosition). A pack that is handed this frame's camera there looks the pixel up where it is
// now, and the old picture stays put while the new one moves over it: every turn of the head smears the picture.
//
// To make a wrong lookup easy to measure, the colour of the terrain is not its texture but a smooth pattern that depends only on where
// the point is in the world. The same point has the same colour in every frame, so a right lookup finds it again and the blend
// changes nothing, and a wrong one finds another point's colour. There is no clamping to the neighbours, on purpose.

// The history buffer keeps its contents from one frame to the next.
const bool colortex2Clear = false;

uniform sampler2D colortex0;
uniform sampler2D colortex2;
uniform sampler2D depthtex0;
uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferModelViewInverse;
uniform mat4 gbufferPreviousModelView;
uniform mat4 gbufferPreviousProjection;
uniform vec3 cameraPosition;
uniform vec3 previousCameraPosition;
varying vec2 texCoord;

/* RENDERTARGETS: 0,2 */
void main() {
    vec3 result = texture2D(colortex0, texCoord).rgb;
    float depth = texture2D(depthtex0, texCoord).r;
    if (depth < 1.0) {
        vec4 view = gbufferProjectionInverse * vec4(vec3(texCoord, depth) * 2.0 - 1.0, 1.0);
        vec4 feet = gbufferModelViewInverse * vec4(view.xyz / view.w, 1.0);
        vec3 now = 0.5 + 0.5 * sin((feet.xyz + cameraPosition) * 0.8 + vec3(0.0, 2.0, 4.0));
        result = now;

        // where the point was on the screen in the last frame
        feet.xyz += cameraPosition - previousCameraPosition;
        vec4 before = gbufferPreviousProjection * (gbufferPreviousModelView * feet);
        vec2 oldCoord = before.xy / before.w * 0.5 + 0.5;
        if (before.w > 0.0 && all(greaterThan(oldCoord, vec2(0.0))) && all(lessThan(oldCoord, vec2(1.0)))) {
            vec4 old = texture2D(colortex2, oldCoord);
            // the history buffer starts empty (alpha 0): nothing to blend then
            if (old.a > 0.5) result = mix(now, old.rgb, 0.9);
        }
    }
    gl_FragData[0] = vec4(result, 1.0);
    gl_FragData[1] = vec4(result, 1.0);
}
