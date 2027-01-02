#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:dynamictransforms.glsl>
uniform sampler2D Sampler0;
layout(location=0) in vec2 texCoord0;
layout(location=1) in vec4 vertexColor;
// Requires the matching vertex shader. Replacing only that stage can break program linking.
layout(location=2) in vec4 bounds;
layout(location=3) in float bodyDistance;
layout(location=4) flat in int band;
layout(location=0) out vec4 fragColor;

void main() {
    vec4 sampleColor = texture(Sampler0,texCoord0)*vertexColor;
    // Linear interpolation of x squared between a and b has slope a+b.
    // Recover both axes independently, regardless of batch offsets or winding.
    vec4 dx = dFdx(bounds), dy = dFdy(bounds);
    vec2 slope = vec2(dx.z,dy.w) / max(abs(vec2(dx.x,dy.y)),vec2(0.0001)) * sign(vec2(dx.x,dy.y));
    // Native nine-slice endpoints are integral. Recover their sum before
    // a derivative error can grow with distance from the tile center.
    slope = round(slope);
    vec2 mid = slope*0.5;
    vec2 halfSquared = bounds.zw - slope*bounds.xy + mid*mid;
    if (sampleColor.a==0.0) discard;
    bool multiline = abs(halfSquared.y-81.0)<0.3;
    if (bodyDistance>0.0 && (multiline || abs(halfSquared.y-100.0)<0.3 || abs(halfSquared.y-0.25)<0.1)) {
        // Forms that scroll their header away use fields of 102, 192 and 280px. The caption draws the whole box.
        // No other widget of a form is cut into parts of these sizes.
        vec2 tile = vec2(abs(mid.x),halfSquared.x);
        const vec2 tiles[7] = vec2[7](vec2(0,2500),vec2(0,9025),vec2(40,9801),vec2(99,1600),
            vec2(50.5,0.25),vec2(95.5,0.25),vec2(139.5,0.25));
        for (int i=0; i<7; i++)
            if (all(lessThan(abs(tile-tiles[i]),vec2(0.1,i<4 ? 0.5 : 0.1)))) discard;
    }
    if (bodyDistance>0.0 && (multiline || abs(halfSquared.y-100.0)<0.3)) {
        // The 200px native nine-slice tiles its interior at 198px.
        // The 178px and 266px tracks have separate one-pixel side tiles.
        if (!multiline && abs(halfSquared.x-0.25)<0.1 &&
            (abs(abs(mid.x)-88.5)<0.1 || abs(abs(mid.x)-132.5)<0.1)) discard;
        bool side = !multiline && abs(halfSquared.x-0.25)<0.1 && abs(abs(mid.x)-131.5)<0.1;
        vec2 size = round(vec2(mid.x, sqrt(max(halfSquared.x,0.0))));
        if (!side && (abs(mid.x-size.x)>=0.1 || abs(halfSquared.x-size.y*size.y)>=0.5)) {
            fragColor = sampleColor*ColorModulator;
            return;
        }
        bool field = (size==vec2(0,52) || size==vec2(0,96) ||
                        size==vec2(-41,99) || size==vec2(99,41));
        if (multiline) {
            // Only the black, opaque 18px interior tiles of the native text sprite.
            if (field && sampleColor==vec4(0,0,0,1)) discard;
            fragColor = sampleColor*ColorModulator;
            return;
        }
        if (field) {
            if (abs(bounds.y-mid.y)<9.0) discard;
            if (band<16) sampleColor.rgb = vec3(0.42+sampleColor.r*0.35);
        }
        if (size==vec2(0,54) || size==vec2(0,88) || size==vec2(-33,99) || size==vec2(99,33)) discard;
        const vec3 thumbs[4] = vec3[4](vec3(16,42,89),vec3(0,66,54),vec3(98,26,52),vec3(53,23,96));
        // A 264px track belongs to a form that scrolls its backgrounds away. Fill it, so that the white value stays readable.
        if (side || size==vec2(-32,99) || size==vec2(99,32)) {
            fragColor = vec4(mix(thumbs[band%4]/255.0,vec3(1.0),0.22),sampleColor.a)*ColorModulator;
            return;
        }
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
        if (abs(mid.x)<129.1 && abs(halfSquared.x-16.0)<0.3) {
            // A light outer rim against dark rails and a dark inner rim against light rails.
            vec2 inset = vec2(4,10)-abs(bounds.xy-mid);
            float distanceToEdge = min(inset.x,inset.y);
            sampleColor.rgb = distanceToEdge<1.0 ? vec3(1.0) : distanceToEdge<2.0 ? vec3(0.0)
                    : thumbs[band%4]/255.0+sampleColor.rgb*0.07;
        }
    }
    fragColor = sampleColor*ColorModulator;
}
