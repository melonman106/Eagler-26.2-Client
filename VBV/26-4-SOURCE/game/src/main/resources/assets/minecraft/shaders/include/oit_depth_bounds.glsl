#ifndef MINECRAFT_OIT_DEPTH_BOUNDS_GLSL
#define MINECRAFT_OIT_DEPTH_BOUNDS_GLSL

EAGLER_FRAG_OUT()

void calculateDepthBounds(float fragmentDeviceDepth, float alpha) {
    float fragmentLinearDepth = deviceToLinearDepth(fragmentDeviceDepth);
    float opaqueFragmentDeviceDepth = alpha > OIT_FULLY_OPAQUE_ALPHA ? fragmentDeviceDepth : 0.0;
    EAGLER_FRAG_COLOR = vec4(-fragmentLinearDepth, fragmentLinearDepth, fragmentDeviceDepth, opaqueFragmentDeviceDepth);
}

#endif
