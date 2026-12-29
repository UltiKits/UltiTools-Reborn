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
layout(location=4) out vec2 trialPoint;
layout(location=5) flat out ivec2 trialOrigin;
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
    // The 240 x 132 glyph spans more than half a 256 x 256 font atlas
    // in both axes. Round off the atlas UV inset before decoding its corners.
    ivec2 uv = ivec2(round(UV0*256.0));
    trialPoint = step(vec2(128.0),vec2(uv))*vec2(240,132);
    trialOrigin = uv-ivec2(trialPoint);
    if (ProjMat[3][3]!=1.0 || ProjMat[0][0]<=0.0 || !(GameTime<0.0)) return;
    float center = floor(ceil(2.0/ProjMat[0][0]-0.001)*0.5);
    float height = ceil(abs(2.0/ProjMat[1][1])-0.001);
    ivec3 rgb = ivec3(round(Color.rgb*255.0));
    // Both marker colors are ordinary dark-control tints without this overlay.
    if (rgb==ivec3(122,171,232) || rgb==ivec3(48,116,202)) vertexColor.a *= 0.64;
    float y = Position.y-min(121.0,height-126.0);
    if (abs(Position.x-center)<=97.0 && (abs(y-10.0)<=11.0 || abs(y-53.0)<=11.0)) {
        if (rgb==ivec3(224)) vertexColor.rgb = vec3(19,34,56)/255.0;
        if (rgb==ivec3(56)) vertexColor.a = 0.0;
    }
#elif !defined(IS_SEE_THROUGH)
    vertexColor *= sample_lightmap(Sampler2,UV2);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    sphericalVertexDistance = fog_spherical_distance(Position);
#endif
}
