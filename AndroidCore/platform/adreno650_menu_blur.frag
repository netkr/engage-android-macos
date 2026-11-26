#version 450

layout(location = 0) in vec4 texCoord;
layout(location = 0) out vec4 color;
layout(set = 0, binding = 1) uniform sampler2D sourceImage;

#ifdef HORIZONTAL
layout(std140, set = 0, binding = 2) uniform BlurParams { vec4 texel; } params;
#else
layout(std140, set = 0, binding = 3) uniform BlurParams { vec4 texel; } params;
#endif

vec3 sampleColor(vec2 uv) {
    return textureLod(sourceImage, uv, 0.0).rgb;
}

void main() {
    vec2 uv = mix(texCoord.xy, vec2(0.0), isnan(texCoord.xy));
    // Literal kernel constants extracted from the matching original shader code.
    vec3 result = sampleColor(uv) * 0.22705078125;
#ifdef HORIZONTAL
    vec2 stepUV = vec2(params.texel.x, 0.0);
    result += (sampleColor(uv - stepUV) + sampleColor(uv + stepUV)) * 0.194580078125;
    result += (sampleColor(uv - 2.0 * stepUV) + sampleColor(uv + 2.0 * stepUV)) * 0.12164306640625;
    result += (sampleColor(uv - 3.0 * stepUV) + sampleColor(uv + 3.0 * stepUV)) * 0.054046630859375;
    result += (sampleColor(uv - 4.0 * stepUV) + sampleColor(uv + 4.0 * stepUV)) * 0.0162200927734375;
#else
    vec2 stepUV = vec2(0.0, params.texel.y);
    vec2 nearStep = stepUV * 1.384615421295166;
    vec2 farStep = stepUV * 3.230769157409668;
    result += (sampleColor(uv - nearStep) + sampleColor(uv + nearStep)) * 0.316162109375;
    result += (sampleColor(uv - farStep) + sampleColor(uv + farStep)) * 0.07025146484375;
#endif
    color = vec4(result, 1.0);
}
