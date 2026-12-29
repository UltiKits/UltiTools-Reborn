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
    vec2 delta = abs(fract(CameraOffset.xz*32.0)-vec2(293,731)/1024.0);
    if (ProjMat[3][3]!=1.0 || ProjMat[0][0]<=0.0 || any(greaterThan(delta,vec2(1.0/65536.0)))) return;
    float center = floor(ceil(2.0/ProjMat[0][0]-0.001)*0.5);
    float height = ceil(abs(2.0/ProjMat[1][1])-0.001);
    ivec3 rgb = ivec3(round(Color.rgb*255.0));
    float y = Position.y-min(121.0,height-126.0);
    if (abs(Position.x-center)<=97.0 && (abs(y-10.0)<=11.0 || abs(y-53.0)<=11.0)) {
        if (rgb==ivec3(224)) vertexColor.rgb = vec3(19,34,56)/255.0;
    }
}
