#version 330
#extension GL_ARB_separate_shader_objects : require
layout(std140) uniform DynamicTransforms { mat4 ModelViewMat; mat4 TextureMat; vec4 ColorModulator; vec3 ModelOffset; };
layout(std140) uniform Projection { mat4 ProjMat; };
layout(std140) uniform Globals {
    ivec3 CameraBlockPos; float GlintAlpha;
    vec3 CameraOffset; float GameTime;
    vec2 ScreenSize; int MenuBlurRadius; int UseRgss;
};
layout(location=0) in vec3 Position;
layout(location=1) in vec2 UV0;
layout(location=2) in vec4 Color;
layout(location=0) out vec2 texCoord0;
layout(location=1) out vec4 vertexColor;
layout(location=2) out vec4 bounds;
layout(location=3) out float row;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position,1.0);
    texCoord0 = UV0;
    vertexColor = Color;
    bounds = vec4(0.0);
    row = 0.0;
    vec2 delta = abs(fract(CameraOffset.xz*32.0)-vec2(293,731)/1024.0);
    if (ProjMat[3][3]!=1.0 || ProjMat[0][0]<=0.0 || any(greaterThan(delta,vec2(1.0/65536.0)))) return;
    float center = floor(ceil(2.0/ProjMat[0][0]-0.001)*0.5);
    float height = ceil(abs(2.0/ProjMat[1][1])-0.001);
    // GUI blits use TL, BL, BR, TR. Each corner predicts the same top and left.
    int corner = gl_VertexIndex & 3;
    row = (corner==1 || corner==2) ? 20.0 : 0.0;
    float top = Position.y-row;
    if (top<33.0 || top+20.0>height-33.0) return;
    float x = Position.x-center;
    float side = corner<2 ? -1.0 : 1.0;
    float handle = x-(corner<2 ? 0.0 : 8.0);
    bounds = vec4(float(x==side*96.0),float(x==side*54.0),
                  abs(handle)<=55.0 && handle<=47.0 && top==min(108.0,height-143.0) ? handle+64.0 : 0.0,top);
}
