#version 330
#extension GL_ARB_separate_shader_objects : require
// The client no longer tells GUI text from see-through world text. The vertex stage checks the projection.
#if !defined(AFFECTED_BY_FOG_AND_LIGHT) && !defined(OIT)
#define PANEL_TEXT
#endif
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>
#ifdef AFFECTED_BY_FOG_AND_LIGHT
#include <minecraft:fog.glsl>
layout(location=0) in float sphericalVertexDistance;
layout(location=1) in float cylindricalVertexDistance;
#endif
layout(location=2) in vec4 vertexColor;
layout(location=3) in vec2 texCoord0;
uniform sampler2D Sampler0;
#ifndef OIT_ALPHA_ONLY
layout(location=0) out vec4 fragColor;
#endif

#if defined(PANEL_TEXT) && !defined(IS_GRAYSCALE)
layout(location=6) in vec4 originalInk;
layout(location=7) in vec2 motionPoint;
layout(location=8) flat in ivec2 motion;

float motionAlpha() {
    if (motion.x < 0) {
        float x = mod(motionPoint.x - 4.0*motion.y + 32.0,64.0)-32.0;
        return 0.26 + 0.57*(1.0-smoothstep(0.0,18.0,abs(x)));
    }
    float radius = float(motion.x)*0.5;
    float distance = abs(length(motionPoint)-0.84*radius)-0.16*radius;
    float coverage = clamp(0.5-distance/abs(dFdx(motionPoint.x)),0.0,1.0);
    if (coverage<=0.0) return 0.0;
    float turn = atan(motionPoint.y,motionPoint.x)/6.28318530718;
    return coverage*(0.12+0.88*fract(turn-float(motion.y)/16.0));
}
layout(location=4) in vec2 curveCorner;
layout(location=5) flat in int curveLow;

ivec4 curveTag(ivec2 origin, int row) {
    return ivec4(round(texelFetch(Sampler0, origin + ivec2((row-1)%2, 1+(row-1)/2), 0) * 255.0));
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

// The bitmap provider uploads the whole cell, including transparent RGB.
// Validate the dimensions and tag before replacing any sampled ink.
int skinTag(ivec2 pos) {
    ivec4 t = ivec4(round(texelFetch(Sampler0,pos,0)*255.0));
    return t.rga == ivec3(93,173,0) ? t.b : -1;
}

float cover(float d, int scale) {
    return clamp(0.5-d*scale,0.0,1.0);
}

float corner(vec2 p, float r) {
    vec2 q = r-p;
    return length(max(q,0.0)) + min(max(q.x,q.y),0.0) - r;
}

// The focus line starts four pixels from the side at depth zero. Limit
// the horizontal reach there, keeping the declared vertical radius.
float plateCorner(vec2 p, float r) {
    return corner(p*vec2(max(1.0,r/4.0),1),r);
}

bool skinFragment(ivec2 at, ivec2 size, int scale, inout vec4 color) {
    vec2 p = (floor(curveCorner*size*scale)+0.5)/scale;
    vec2 edge = min(p,vec2(size)-p);
    float a;
    vec3 tint = vec3(1);
    if (size == ivec2(139,20)) {
        int n = skinTag(at);
        if (n<0) n = skinTag(at+ivec2(138,0));
        if (n<0 || n==6 || n==7 || n==8 || n>10) return false;
        if (n<4) {
            edge.x = (n&1)==0 ? p.x : 139.0-p.x;
            float d = corner(edge,4.0);
            if (n<2) a = edge.x<4.0 && edge.y<4.0 ? 1.0 : 0.0;
            else {
                // Keep the native hover signal on the straight rim only.
                float rim = 150.0/255.0;
                float inner = cover(d+1.0,scale);
                a = cover(d,scale);
                float hover = smoothstep(4.0,7.0,max(edge.x,edge.y));
                float shade = mix(rim,1.0,inner);
                // Match the bitmap rim. Preserve the surface contribution over black
                // while admitting only 30/255 of the native white highlight.
                float opacity = mix(1.0,225.0/255.0,hover*(1.0-inner));
                a *= opacity;
                tint *= shade/opacity;
            }
        } else if (n<=5) {
            vec2 q = abs(p-vec2(16.5,10.5));
            if (n==4) q.x = max(q.x-9.0,0.0);
            a = cover(length(q)-(n==4 ? 7.5 : 5.5),scale);
        } else a = 0.0;
    } else if (size.x==158 && size.y>=17 && size.y<=170 && (size.y-8)%9==0) {
        int n = skinTag(at+ivec2(1,0));
        if (n<0) n = skinTag(at+ivec2(156,0));
        if (n<6 || n>8) return false;
        if (n!=6) edge.x = n==7 ? p.x : 158.0-p.x;
        float d = plateCorner(edge,7.0);
        float inner = cover(plateCorner(edge-1.0,6.0),scale);
        // Fill beneath the inner transition but not beneath the outer one.
        a = n==6 ? step(0.00001,inner) : cover(d,scale)-inner;
    } else if (size.x==9 && size.y>=37) {
        ivec2 tag = at+ivec2(0,size.y-1);
        int r = skinTag(tag)-16;
        int n = skinTag(tag+ivec2(1,0))-32;
        int h = skinTag(tag+ivec2(2,0))-48;
        if (r<0 || r>8 || n<0 || n>5 || (h!=20 && h!=38 && h!=56)) return false;
        edge = vec2((n&1)==0 ? p.x : 9.0-p.x,min(p.y,h-p.y));
        float d = corner(edge,float(r));
        float inner = cover(d+1.0,scale);
        // The opaque outside mask is last, over both native rim and tint.
        a = n<2 ? inner*38.0/255.0 : n<4 ? (1.0-inner)*205.0/255.0 : 1.0-cover(d,scale);
        if (p.y>=h) a = 0.0;
    } else if (size.x==9 && (size.y==16 || size.y==1) && skinTag(at+ivec2(8,0))==12) {
        int code = (4096-curveLow)&4095;
        if (code>508) return false;
        float offset = code>=256 ? 1.0-p.y : p.y;
        code &= 255;
        float side = code<128 ? p.x : 8.0-p.x;
        int i = (code%32)-1;
        float r = floor((1.0+sqrt(float(1+8*max(i,0))))*0.5);
        float depth = float(i)-r*(r-1.0)*0.5;
        a = code==0 ? 1.0 : cover(plateCorner(vec2(side+float(code/32%4),depth+offset),r),scale);
        if (p.y>=1.0 || p.x>=8.0) a = 0.0;
    } else return false;
    color = originalInk * ColorModulator * vec4(tint,a);
    return true;
}

bool curveFragment(inout vec4 color) {
    // Differentiate before any nonuniform branch. Reconstruct the two atlas bounds,
    // even on a single triangle of a glyph whose origin is nowhere near (0,0).
    vec2 uv = texCoord0 * 256.0;
    vec2 rate = vec2(dFdx(curveCorner.x), dFdy(curveCorner.y));
    vec2 uvRate = vec2(dFdx(uv.x), dFdy(uv.y));
    if (textureSize(Sampler0, 0) != ivec2(256) ||
        abs(rate.x) < 0.0001 || abs(rate.y) < 0.0001) return false;
    if (motion.y<0) return false;
    vec2 span = uvRate / rate;
    ivec2 size = ivec2(round(span+0.02));
    float h = float(size.y);
    ivec2 origin = ivec2(round(uv - curveCorner * span - 0.01));
    if (h<=0.0 || any(lessThan(origin,ivec2(0))) || any(greaterThan(origin+size,ivec2(256)))) return false;
    int scale = int(round(1.0 / (h * abs(rate.y))));
    if (scale < 1 || scale > 4) return false;
    if ((size.x==9 || size.x==139 || size.x==158) && skinFragment(origin,size,scale,color)) return true;
    if ((h != 3.0 && h != 7.0 && h != 13.0) || abs(span.y+0.02-h)>0.01) return false;
    if (any(lessThan(origin, ivec2(0))) || any(greaterThan(origin, ivec2(254, 253)))) return false;
    if (curveTag(origin, 1) != ivec4(93,173,19,1) ||
        curveTag(origin, 2) != ivec4(241,126,136,1) ||
        curveTag(origin, 3) != ivec4(44,247,185,1)) return false;
    ivec4 tag = curveTag(origin, 4);
    if (tag.r != 172 || tag.a != 1 || tag.g > 3) return false;
    float width = tag.g == 2 ? 2.0 : max(2.0, float(tag.b));
    if (abs(span.x + 0.02 - width) > 0.1 || origin.x + int(width) > 256) return false;
    float alpha = 0.0;
    if ((tag.g & 1) != 0 && curveCorner.y*h < 1.0 && curveCorner.x*width < tag.b) alpha = 1.0;
    if (tag.g == 2) {
        vec2 local = curveCorner * vec2(2,h) + vec2(float(curveLow) / 4096.0 - 1.0, 0.0);
        if (all(greaterThanEqual(local, vec2(0))) && all(lessThan(local, vec2(1)))) {
            vec2 p = (floor(local * scale) + 0.5) / scale - 0.5;
            alpha = curveAlpha(tag.b * 4096 + curveLow, p, scale);
        }
    }
    color = originalInk * ColorModulator * vec4(1,1,1,alpha);
    return true;
}
#endif

void main() {
    vec4 sampleInk = texture(Sampler0,texCoord0);
#ifdef IS_GRAYSCALE
    sampleInk = sampleInk.rrrr;
#endif
    vec4 ink = sampleInk * vertexColor * ColorModulator;
#if defined(PANEL_TEXT) && !defined(IS_GRAYSCALE)
    if (motion.x!=0) {
        fragColor = originalInk * ColorModulator * vec4(1,1,1,motionAlpha());
        return;
    }
    if (curveFragment(ink)) {
        if (ink.a <= 0.0) discard;
        fragColor = ink;
        return;
    }
#endif
    if (ink.a < 0.1) discard;
#ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z,ink.a);
#else
#ifdef AFFECTED_BY_FOG_AND_LIGHT
    ink = apply_fog(ink,sphericalVertexDistance,cylindricalVertexDistance,
        FogEnvironmentalStart,FogEnvironmentalEnd,FogRenderDistanceStart,FogRenderDistanceEnd,FogColor);
#endif
#ifdef OIT_ACCUMULATE
    ink = sampleColorForAccumulation(ink);
#endif
    fragColor = ink;
#endif
}
