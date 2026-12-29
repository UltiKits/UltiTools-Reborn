#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:projection.glsl>
#include <minecraft:dynamictransforms.glsl>
layout(location=0) in vec3 Position;
layout(location=1) in vec4 Color;
layout(location=2) in vec2 UV0;
layout(location=2) out vec4 vertexColor;
layout(location=3) out vec2 texCoord0;
#ifdef IS_GUI
#include <minecraft:globals.glsl>
layout(location=4) out vec2 curveCorner;
layout(location=5) flat out int curveLow;
layout(location=6) out vec4 originalInk;
#elif !defined(IS_SEE_THROUGH)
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
#ifdef IS_GUI
    // FontTexture insets each end by .01 texels, independent of vertex order.
    curveCorner = step(vec2(0.5), fract(UV0 * 256.0));
    curveLow = int(round(fract(Position.x) * 4096.0)) & 4095;
    originalInk = Color;
    if (ProjMat[3][3]!=1.0 || ProjMat[0][0]<=0.0 || !(GameTime<0.0)) return;
    float center = floor(ceil(2.0/ProjMat[0][0]-0.001)*0.5);
    float height = ceil(abs(2.0/ProjMat[1][1])-0.001);
    ivec3 rgb = ivec3(round(Color.rgb*255.0));
    int band = clamp(int((GameTime+1.0)*32.0),0,31);
    const vec3 ink[8] = vec3[8](vec3(19,34,56),vec3(0),vec3(12,68,58),vec3(85,32,65),
        vec3(255),vec3(213,232,255),vec3(184,250,218),vec3(255,225,184));
    if (abs(Position.x-center)<=141.0 && Position.y>=33.0 && Position.y<=height-33.0) {
        if (rgb==ivec3(224)) vertexColor.rgb = ink[band/4]/255.0;
        if (rgb==ivec3(56)) vertexColor.a = 0.0;
    }
#elif !defined(IS_SEE_THROUGH)
    vertexColor *= sample_lightmap(Sampler2,UV2);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    sphericalVertexDistance = fog_spherical_distance(Position);
#endif
}
