#version 450

layout(location = 0) in vec4 texCoord;
layout(location = 0) out vec4 color;
layout(set = 0, binding = 1) uniform sampler2D highlights;

vec3 sampleHighlights(vec2 uv) {
    return textureLod(highlights, uv, 0.0).rgb;
}

// The tested driver corrupts reads from the coarser bloom target. Approximate
// its spread from the intact highlights. Offsets are in source texels and the
// weights sum to one so that a uniformly lit region retains its brightness.
void main() {
    vec2 uv = mix(texCoord.xy, vec2(0.0), isnan(texCoord.xy));
    vec2 texel = 1.0 / vec2(textureSize(highlights, 0));
    vec2 nearOffset = 4.5 * texel;
    vec2 midOffset = 13.0 * texel;
    vec2 farOffset = 55.0 * texel;

    vec3 nearLight = sampleHighlights(uv + nearOffset)
                   + sampleHighlights(uv + vec2(-nearOffset.x, nearOffset.y))
                   + sampleHighlights(uv + vec2(nearOffset.x, -nearOffset.y))
                   + sampleHighlights(uv - nearOffset);
    vec3 midLight = sampleHighlights(uv + vec2(midOffset.x, 0.0))
                  + sampleHighlights(uv - vec2(midOffset.x, 0.0))
                  + sampleHighlights(uv + vec2(0.0, midOffset.y))
                  + sampleHighlights(uv - vec2(0.0, midOffset.y));
    vec3 farLight = sampleHighlights(uv + farOffset)
                  + sampleHighlights(uv + vec2(-farOffset.x, farOffset.y))
                  + sampleHighlights(uv + vec2(farOffset.x, -farOffset.y))
                  + sampleHighlights(uv - farOffset);
    vec3 bloom = sampleHighlights(uv) * 0.387454
               + nearLight * 0.06478565 + midLight * 0.04427303 + farLight * 0.04407791;
    color = vec4(bloom, 1.0);
}
