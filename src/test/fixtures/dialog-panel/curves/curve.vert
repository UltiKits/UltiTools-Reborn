#ifdef IS_GUI
// Insert before main in core/text.vsh. Call after assigning texCoord0.
layout(location=4) out vec2 curveCorner;
layout(location=5) flat out int curveLow;

void curveVertex(float x, vec2 uv) {
    // FontTexture insets both ends by 0.01 texels, independently on each axis.
    curveCorner = step(vec2(0.5), fract(uv * 256.0));
    curveLow = int(round(fract(x) * 4096.0)) & 4095;
}
#endif
