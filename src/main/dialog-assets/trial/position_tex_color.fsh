#version 330
#extension GL_ARB_separate_shader_objects : require
layout(std140) uniform DynamicTransforms { mat4 ModelViewMat; mat4 TextureMat; vec4 ColorModulator; vec3 ModelOffset; };
uniform sampler2D Sampler0;
layout(location=0) in vec2 texCoord0;
layout(location=1) in vec4 vertexColor;
layout(location=2) in vec4 bounds;
layout(location=3) in float handleTop;
layout(location=0) out vec4 fragColor;

void main() {
    vec4 sampleColor = texture(Sampler0,texCoord0)*vertexColor;
    // Linear interpolation of x squared between a and b has slope a+b.
    // Recover both axes independently, regardless of batch offsets or winding.
    vec4 dx = dFdx(bounds), dy = dFdy(bounds);
    vec2 slope = vec2(dx.z,dy.w) / max(abs(vec2(dx.x,dy.y)),vec2(0.0001)) * sign(vec2(dx.x,dy.y));
    vec2 mid = slope*0.5;
    vec2 halfSquared = bounds.zw - slope*bounds.xy + mid*mid;
    float edge = fwidth(handleTop);
    if (sampleColor.a==0.0) discard;
    if (handleTop>0.9999 && edge<0.0001 && abs(halfSquared.y-100.0)<0.3) {
        if (abs(mid.x)<0.1 && abs(halfSquared.x-9216.0)<0.5)
            sampleColor.rgb = abs(bounds.y-mid.y)>9.0 ? vec3(0.42+sampleColor.r*0.35) : vec3(1.0);
        if (abs(mid.x)<0.1 && abs(halfSquared.x-2916.0)<0.5) sampleColor.rgb = vec3(0.72,0.84,0.97);
        if (abs(mid.x)<51.1 && abs(mid.y-10.0)<0.1 && abs(halfSquared.x-16.0)<0.3)
            sampleColor.rgb = vec3(0.08,0.20,0.38)+sampleColor.rgb*0.13;
    }
    fragColor = sampleColor*ColorModulator;
}
