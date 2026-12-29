#version 330
#extension GL_ARB_separate_shader_objects : require
layout(std140) uniform DynamicTransforms { mat4 ModelViewMat; mat4 TextureMat; vec4 ColorModulator; vec3 ModelOffset; };
uniform sampler2D Sampler0;
layout(location=0) in vec2 texCoord0;
layout(location=1) in vec4 vertexColor;
// Requires the matching vertex shader. Replacing only that stage can break program linking.
layout(location=2) in vec4 bounds;
layout(location=3) in float handleTop;
layout(location=4) flat in int band;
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
    bool multiline = abs(halfSquared.y-81.0)<0.3;
    if (handleTop>0.9999 && edge<0.0001 && (multiline || abs(halfSquared.y-100.0)<0.3)) {
        // The 200px native nine-slice tiles its interior at 198px.
        vec2 size = round(vec2(mid.x, sqrt(max(halfSquared.x,0.0))));
        if (abs(mid.x-size.x)>=0.1 || abs(halfSquared.x-size.y*size.y)>=0.5) {
            fragColor = sampleColor*ColorModulator;
            return;
        }
        bool field = (size==vec2(0,52) || size==vec2(0,96) ||
                        size==vec2(-41,99) || size==vec2(99,41));
        if (multiline) {
            // Only the black, opaque 18px interior tiles of the native text sprite.
            if (band<16 && field && sampleColor==vec4(0,0,0,1)) sampleColor.rgb = vec3(1.0);
            fragColor = sampleColor*ColorModulator;
            return;
        }
        if (band<16 && field)
            sampleColor.rgb = abs(bounds.y-mid.y)>9.0 ? vec3(0.42+sampleColor.r*0.35) : vec3(1.0);
        if (abs(mid.x)<0.1 && abs(halfSquared.x-2916.0)<0.5) sampleColor.rgb = vec3(0.72,0.84,0.97);
        if (size==vec2(0,88) || size==vec2(-33,99) || size==vec2(99,33))
            sampleColor.rgb = vec3(0.24,0.34,0.46);
        const vec3 thumbs[4] = vec3[4](vec3(16,42,89),vec3(0,66,54),vec3(98,26,52),vec3(53,23,96));
        // The final 8px tile of a centered 208px widget also has its center at +99.
        // Only a handle has a bright interior and a black or white right rim.
        if (size==vec2(99,4)) {
            vec2 uv = texCoord0 - (bounds.xy-mid-0.5)/vec2(textureSize(Sampler0,0));
            float rim = textureLodOffset(Sampler0,uv,0.0,ivec2(3,0)).r;
            if ((rim>0.01 && rim<0.99) || textureLod(Sampler0,uv,0.0).r<0.1) {
                fragColor = sampleColor*ColorModulator;
                return;
            }
        }
        if (abs(mid.x)<129.1 && abs(halfSquared.x-16.0)<0.3)
            sampleColor.rgb = thumbs[band%4]/255.0+sampleColor.rgb*0.07;
    }
    fragColor = sampleColor*ColorModulator;
}
