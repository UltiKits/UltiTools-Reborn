#if defined(IS_GUI) && !defined(IS_GRAYSCALE) && !defined(OIT_ALPHA_ONLY)
// Insert before main in core/text.fsh. Use the result before vanilla's alpha cutoff.
layout(location=4) in vec2 curveCorner;
layout(location=5) flat in int curveLow;

ivec4 curveTag(ivec2 origin, int row) {
    return ivec4(round(texelFetch(Sampler0, origin + ivec2(0, row), 0) * 255.0));
}

float curveAlpha(int code, vec2 p, int scale) {
    float distance;
    if (code < 640000) {
        // Twice the cell-center displacement. Its components have equal parity.
        int i = code / 12;
        int x = i % 325 - 162;
        vec2 v = vec2(x, 2 * (i / 325) - 162 + (x & 1));
        float diameter = floor(length(v) + 0.5) + float(code % 3 - 1);
        distance = length(v * 0.5 + p) - diameter * 0.5;
        int side = (code / 3) % 4;
        if (side == 1) distance = -distance;
        if (side >= 2) {
            float outer = clamp(0.5 - distance * scale, 0.0, 1.0);
            return outer - clamp(0.5 - (distance + 0.5 * (side - 1)) * scale, 0.0, 1.0);
        }
    } else if (code < 1033216) {
        int i = code - 640000;
        float angle = float(i / 256) * (6.28318530718 / 1024.0);
        float offset = float(i % 256 - 128);
        float u = dot(p, vec2(cos(angle), sin(angle)));
        distance = i < 262144 ? u + offset / 160.0 : abs(u + offset / 100.0) - 0.5;
    } else {
        // Intersections: one sample owns each screen pixel at the four supported scales.
        int i = code - 1033216;
        ivec2 xy = ivec2(floor((p + 0.5) * scale));
        int slot = (scale - 1) * scale * (2 * scale - 1) / 6 + xy.y * scale + xy.x;
        return i / 256 == slot ? float(i % 256) / 255.0 : 0.0;
    }
    return clamp(0.5 - distance * scale, 0.0, 1.0);
}

bool curveFragment(inout vec4 color) {
    // Differentiate before any nonuniform branch. Reconstruct the two atlas bounds,
    // even on a single triangle of a glyph whose origin is nowhere near (0,0).
    vec2 uv = texCoord0 * 256.0;
    vec2 rate = vec2(dFdx(curveCorner.x), dFdy(curveCorner.y));
    vec2 uvRate = vec2(dFdx(uv.x), dFdy(uv.y));
    if (textureSize(Sampler0, 0) != ivec2(256) ||
        abs(rate.x) < 0.0001 || abs(rate.y) < 0.0001) return false;
    vec2 span = uvRate / rate;
    if (abs(span.y - 6.98) > 0.01) return false;
    ivec2 origin = ivec2(round(uv - curveCorner * span - 0.01));
    if (any(lessThan(origin, ivec2(0))) || any(greaterThan(origin, ivec2(255, 249)))) return false;
    if (curveTag(origin, 1) != ivec4(93,173,19,1) ||
        curveTag(origin, 2) != ivec4(241,126,136,1) ||
        curveTag(origin, 3) != ivec4(44,247,185,1)) return false;
    ivec4 tag = curveTag(origin, 4);
    if (tag.r != 172 || tag.a != 1 || tag.g > 2) return false;
    float width = tag.g == 2 ? 2.0 : float(tag.b);
    if (abs(span.x + 0.02 - width) > 0.1 || origin.x + int(width) > 256) return false;
    int scale = int(round(1.0 / (7.0 * abs(rate.y))));
    if (scale < 1 || scale > 4) return false;
    float alpha = 0.0;
    if (tag.g == 1 && curveCorner.y < 1.0 / 7.0) alpha = 1.0;
    if (tag.g == 2) {
        vec2 local = curveCorner * vec2(2,7) + vec2(float(curveLow) / 4096.0 - 1.0, 0.0);
        if (all(greaterThanEqual(local, vec2(0))) && all(lessThan(local, vec2(1)))) {
            vec2 p = (floor(local * scale) + 0.5) / scale - 0.5;
            alpha = curveAlpha(tag.b * 4096 + curveLow, p, scale);
        }
    }
    color = vertexColor * ColorModulator * vec4(1,1,1,alpha);
    return true;
}
#endif
