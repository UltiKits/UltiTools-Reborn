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
layout(location=1) in vec4 Color;
layout(location=0) out vec4 vertexColor;

// The insertion caret is a solid fill. The append caret is a text underscore.
void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position,1.0);
    vertexColor = Color;
    if (ProjMat[3][3]!=1.0 || ProjMat[0][0]<=0.0 || !(GameTime<0.0)) return;
    float center = floor(ceil(2.0/ProjMat[0][0]-0.001)*0.5);
    float height = ceil(abs(2.0/ProjMat[1][1])-0.001);
    ivec3 rgb = ivec3(round(Color.rgb*255.0));
    int band = clamp(int((GameTime+1.0)*32.0),0,31);
    const vec3 ink[8] = vec3[8](vec3(19,34,56),vec3(0),vec3(12,68,58),vec3(85,32,65),
        vec3(255),vec3(213,232,255),vec3(184,250,218),vec3(255,225,184));
    if (abs(Position.x-center)<=141.0 && Position.y>=33.0 && Position.y<=height-33.0) {
        if (rgb==ivec3(224)) vertexColor.rgb = ink[band/4]/255.0;
    }
}
