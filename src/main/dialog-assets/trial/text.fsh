#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>
uniform sampler2D Sampler0;
layout(location=2) in vec4 vertexColor;
layout(location=3) in vec2 texCoord0;
#ifndef OIT_ALPHA_ONLY
layout(location=0) out vec4 fragColor;
#endif
#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#include <minecraft:fog.glsl>
layout(location=0) in float sphericalVertexDistance;
layout(location=1) in float cylindricalVertexDistance;
#endif
#ifdef IS_GUI
layout(location=4) in vec2 trialPoint;
layout(location=5) flat in ivec2 trialOrigin;

ivec3 tag(int i) {
    return ivec3(round(texelFetch(Sampler0,trialOrigin+ivec2(i,0),0).rgb*255.0));
}

bool comparisonGlyph() {
    if (textureSize(Sampler0,0)!=ivec2(256) || any(lessThan(trialOrigin,ivec2(0))) ||
            any(greaterThan(trialOrigin,ivec2(16,124)))) return false;
    return tag(0)==ivec3(233,239,247) && tag(1)==ivec3(234,241,249) && tag(2)==ivec3(235,239,248);
}

float box(vec2 p, vec2 halfSize, float radius) {
    vec2 q = abs(p)-halfSize+radius;
    return length(max(q,0.0))+min(max(q.x,q.y),0.0)-radius;
}

float coverage(float distance, float pixel) {
    return clamp(0.5-distance/pixel,0.0,1.0);
}

vec3 card(vec2 p, float pixel) {
    vec3 blue = vec3(23,108,224);
    vec3 mint = vec3(12,157,137);
    vec3 white = vec3(255);
    float edge = box(p-vec2(60,66),vec2(54,59),14.0);
    vec3 c = mix(vec3(234,240,248),vec3(116,140,169),coverage(edge,pixel));
    c = mix(c,white,coverage(edge+1.0,pixel));
    c = mix(c,blue,coverage(box(p-vec2(38,32),vec2(21,11),11.0),pixel));
    c = mix(c,white,coverage(length(p-vec2(48,32))-8.0,pixel));
    c = mix(c,blue,coverage(length(p-vec2(74,32))-4.0,pixel));
    c = mix(c,mint,coverage(length(p-vec2(89,32))-7.0,pixel));
    vec2 q = p-vec2(60,83);
    vec3 segment = mix(blue,vec3(215,229,246),coverage(-min(q.x,q.y),pixel));
    c = mix(c,segment,coverage(abs(length(q)-26.0)-5.0,pixel));
    return mix(c,mint,coverage(length(q)-6.0,pixel))/255.0;
}
#endif

void main() {
    vec4 ink = texture(Sampler0,texCoord0);
#ifdef IS_GRAYSCALE
    ink = ink.rrrr;
#elif defined(IS_GUI)
    float pixel = max(length(dFdx(trialPoint)),0.0001);
    if (trialPoint.x>=120.0 && comparisonGlyph())
        ink.rgb = card(trialPoint-vec2(120,0),pixel);
#endif
    vec4 c = ink*vertexColor*ColorModulator;
    if (c.a<0.1) discard;
#ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z,c.a);
#else
#ifdef OIT_ACCUMULATE
    c = sampleColorForAccumulation(c);
#endif
#if !defined(IS_GUI) && !defined(IS_SEE_THROUGH)
#ifdef OIT_ACCUMULATE
    vec4 fog = vec4(FogColor.rgb*c.a,FogColor.a);
#else
    vec4 fog = FogColor;
#endif
    c = apply_fog(c,sphericalVertexDistance,cylindricalVertexDistance,FogEnvironmentalStart,FogEnvironmentalEnd,FogRenderDistanceStart,FogRenderDistanceEnd,fog);
#endif
    fragColor = c;
#endif
}
