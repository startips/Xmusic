#include <metal_stdlib>
using namespace metal;

struct FluidVertexOut {
    float4 position [[position]];
};

struct FluidUniforms {
    float4 resolutionAndTime; // (width, height, timeSec, 0)
    float4 baseColor;         // (r, g, b, 1)
    float4 orb0;              // (cx, cy, radius, alphaScale)
    float4 orb1;
    float4 orb2;
    float4 orb3;
    float4 col0;              // (r, g, b, a)
    float4 col1;
    float4 col2;
    float4 col3;
};

vertex FluidVertexOut fluidBgVertex(uint vid [[vertex_id]]) {
    constexpr float2 positions[3] = {
        float2(-1.0, -1.0),
        float2( 3.0, -1.0),
        float2(-1.0,  3.0)
    };
    FluidVertexOut out;
    out.position = float4(positions[vid], 0.0, 1.0);
    return out;
}

static inline float ign(float2 p) {
    return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
}

static inline float3 blendOrb(float3 bg, float2 p, float4 orb, float4 col) {
    float r = max(orb.z, 1.0);
    float d = length(p - orb.xy) / r;
    float falloff = 1.0 - smoothstep(0.0, 1.0, d);
    float alpha = clamp(col.a * falloff * orb.w, 0.0, 1.0);
    return mix(bg, col.rgb, alpha);
}

fragment half4 fluidBgFragment(
    FluidVertexOut in [[stage_in]],
    constant FluidUniforms &u [[buffer(0)]]
) {
    float2 fragCoord = in.position.xy;
    float2 safeRes = max(u.resolutionAndTime.xy, float2(1.0));
    float timeSec = u.resolutionAndTime.z;
    float2 uv = fragCoord / safeRes;
    float maxDim = max(safeRes.x, safeRes.y);

    float w1 = sin(uv.y * 3.1 + timeSec * 0.45 + cos(uv.x * 2.3 - timeSec * 0.32));
    float w2 = cos(uv.x * 2.9 - timeSec * 0.38 + sin(uv.y * 2.5 + timeSec * 0.27));
    float2 p = fragCoord + (maxDim * 0.038) * float2(w1, w2);

    float3 rgb = u.baseColor.rgb;
    rgb = blendOrb(rgb, p, u.orb0, u.col0);
    rgb = blendOrb(rgb, p, u.orb1, u.col1);
    rgb = blendOrb(rgb, p, u.orb2, u.col2);
    rgb = blendOrb(rgb, p, u.orb3, u.col3);

    float dither = (ign(fragCoord) - 0.5) * (3.0 / 255.0);
    rgb = clamp(rgb + dither, 0.0, 1.0);
    return half4(half3(rgb), half(1.0));
}
