#version 330
#extension GL_ARB_separate_shader_objects : require
layout(std140) uniform DynamicTransforms { mat4 ModelViewMat; mat4 TextureMat; vec4 ColorModulator; vec3 ModelOffset; };
uniform sampler2D Sampler0;
layout(location=0) in vec2 texCoord0;
layout(location=1) in vec4 vertexColor;
layout(location=2) in vec4 bounds;
layout(location=3) in float row;
layout(location=0) out vec4 fragColor;

void main() {
    vec4 sampleColor = texture(Sampler0,texCoord0)*vertexColor;
    vec4 change = fwidth(bounds);
    if (sampleColor.a==0.0) discard;
    // Reject triangles whose opposite edges disagree, including partial tiles.
    if (change.w<0.0001) {
        if (bounds.x>0.9999 && change.x<0.0001)
            sampleColor.rgb = min(row,20.0-row)<1.0 ? vec3(0.42+sampleColor.r*0.35) : vec3(1.0);
        if (bounds.y>0.9999 && change.y<0.0001) sampleColor.rgb = vec3(0.72,0.84,0.97);
        if (bounds.z>1.0 && change.z<0.0001) sampleColor.rgb = vec3(0.08,0.20,0.38)+sampleColor.rgb*0.13;
    }
    fragColor = sampleColor*ColorModulator;
}
