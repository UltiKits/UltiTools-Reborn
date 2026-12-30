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
layout(location=3) out float bodyDistance;
layout(location=4) flat out int band;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position,1.0);
    texCoord0 = UV0;
    vertexColor = Color;
    bounds = vec4(0.0);
    bodyDistance = -1.0;
    band = clamp(int((GameTime+1.0)*32.0),0,31);
    if (ProjMat[3][3]!=1.0 || ProjMat[0][0]<=0.0 || !(GameTime<0.0)) return;
    float center = floor(ceil(2.0/ProjMat[0][0]-0.001)*0.5);
    float height = ceil(abs(2.0/ProjMat[1][1])-0.001);
    vec2 p = Position.xy - vec2(center, min(108.0,height-143.0));
    bounds = vec4(p,p*p);
    // A native tile spans at most 20px. At either clip edge this signed
    // distance interpolates linearly, even when one end is off screen.
    bodyDistance = min(Position.y-33.0,height-33.0-Position.y);
}
