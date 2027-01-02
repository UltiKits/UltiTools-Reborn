#version 330
#extension GL_ARB_separate_shader_objects : require
// The client no longer tells GUI text from see-through world text. The vertex stage checks the projection.
#if !defined(AFFECTED_BY_FOG_AND_LIGHT) && !defined(OIT)
#define PANEL_TEXT
#endif
#include <minecraft:projection.glsl>
#include <minecraft:dynamictransforms.glsl>
layout(location=0) in vec3 Position;
layout(location=1) in vec4 Color;
layout(location=2) in vec2 UV0;
layout(location=2) out vec4 vertexColor;
layout(location=3) out vec2 texCoord0;
#ifdef PANEL_TEXT
#include <minecraft:globals.glsl>
layout(location=4) out vec2 curveCorner;
layout(location=5) flat out int curveLow;
layout(location=6) out vec4 originalInk;
uniform sampler2D Sampler0;
layout(location=7) out vec2 motionPoint;
layout(location=8) flat out ivec2 motion;

bool expandMotion(int payload) {
    // Inline sprites use exact atlas bounds. Font glyphs have an inset.
    ivec2 size = textureSize(Sampler0,0);
    vec2 uv = UV0 * size;
    if (payload < 1 || payload > 4032 || uv != round(uv)) return false;
    for (int i=0; i<4; i++) {
        ivec2 corner = ivec2(i&1,i>>1);
        ivec2 at = ivec2(uv)-corner*16;
        if (any(lessThan(at,ivec2(0))) || any(greaterThan(at+16,size))) continue;
        if (ivec4(round(texelFetch(Sampler0,at,0)*255.0)) != ivec4(93,173,19,1) ||
            ivec4(round(texelFetch(Sampler0,at+ivec2(1,0),0)*255.0)) != ivec4(241,126,136,1)) continue;
        ivec4 tag = ivec4(round(texelFetch(Sampler0,at+ivec2(2,0),0)*255.0));
        if (tag.r!=172 || tag.a!=1 || tag.g>5 || tag.b>15) continue;
        int code = payload-1;
        bool spin = tag.g==0;
        int h = 1 + (spin ? code/14 : (tag.g-1)*36 + code/112);
        if (h<8 || h>162) continue;
        int w = spin ? h : 1+code/14%8;
        vec2 extent = vec2(w,h);
        vec2 pos = vec2(floor(Position.x)+max(0,8-w),Position.y+float(code%14+2-h));
        pos += corner*(extent-8.0);
        gl_Position = ProjMat * ModelViewMat * vec4(pos,Position.z,1.0);
        motionPoint = spin ? (vec2(corner)-0.5)*extent : pos;
        motion = ivec2(spin ? h : -1,tag.b);
        return true;
    }
    return false;
}
#elif defined(AFFECTED_BY_FOG_AND_LIGHT)
#include <minecraft:sample_lightmap.glsl>
#include <minecraft:fog.glsl>
layout(location=3) in ivec2 UV2;
uniform sampler2D Sampler2;
layout(location=0) out float sphericalVertexDistance;
layout(location=1) out float cylindricalVertexDistance;
#endif

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position,1.0);
    texCoord0 = UV0;
    vertexColor = Color;
#ifdef PANEL_TEXT
    // FontTexture insets each end by .01 texels, independent of vertex order.
    curveCorner = step(vec2(0.5), fract(UV0 * 256.0));
    curveLow = int(round(fract(Position.x) * 4096.0)) & 4095;
    originalInk = Color;
    motionPoint = vec2(0);
    motion = ivec2(0,-1);
    if (ProjMat[3][3]!=1.0) return;
    motion.y = 0;
    if (expandMotion(curveLow)) return;
    if (ProjMat[0][0]<=0.0 || !(GameTime<0.0)) return;
    float center = floor(ceil(2.0/ProjMat[0][0]-0.001)*0.5);
    float height = ceil(abs(2.0/ProjMat[1][1])-0.001);
    ivec3 rgb = ivec3(round(Color.rgb*255.0));
    int band = clamp(int((GameTime+1.0)*32.0),0,31);
    const vec3 ink[8] = vec3[8](vec3(19,34,56),vec3(0),vec3(12,68,58),vec3(85,32,65),
        vec3(255),vec3(213,232,255),vec3(184,250,218),vec3(255,225,184));
    // One line of slack, so that a partly scrolled glyph changes as a whole.
    if (abs(Position.x-center)<=141.0 && Position.y>=24.0 && Position.y<=height-24.0) {
        if (rgb==ivec3(224)) vertexColor.rgb = ink[band/4]/255.0;
        if (rgb==ivec3(56)) vertexColor.a = 0.0;
        // The next widget covers a character count. It is skipped while only the first six pixels of the count show.
        if ((rgb==ivec3(160) || rgb==ivec3(40)) && Position.y>=height-39.0) vertexColor.a = 0.0;
    }
#elif defined(AFFECTED_BY_FOG_AND_LIGHT)
    vertexColor *= sample_lightmap(Sampler2,UV2);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    sphericalVertexDistance = fog_spherical_distance(Position);
#endif
}
