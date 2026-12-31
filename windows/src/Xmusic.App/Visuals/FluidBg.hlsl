// 1:1 HLSL port of macOS FluidBg.metal (4-Orb domain-warped gradient + IGN anti-banding dither).
// Render target MUST use non-sRGB DXGI_FORMAT_B8G8R8A8_UNORM to match macOS bgra8Unorm.

cbuffer FluidUniforms : register(b0)
{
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

struct VSOut
{
    float4 position : SV_POSITION;
};

VSOut VSMain(uint vid : SV_VertexID)
{
    static const float2 positions[3] = {
        float2(-1.0, -1.0),
        float2( 3.0, -1.0),
        float2(-1.0,  3.0)
    };
    VSOut o;
    o.position = float4(positions[vid], 0.0, 1.0);
    return o;
}

float ign(float2 p)
{
    return frac(52.9829189 * frac(dot(p, float2(0.06711056, 0.00583715))));
}

float3 blendOrb(float3 bg, float2 p, float4 orb, float4 col)
{
    float r = max(orb.z, 1.0);
    float d = length(p - orb.xy) / r;
    float falloff = 1.0 - smoothstep(0.0, 1.0, d);
    float alpha = saturate(col.a * falloff * orb.w);
    return lerp(bg, col.rgb, alpha);
}

float4 PSMain(VSOut input) : SV_TARGET
{
    float2 fragCoord = input.position.xy;
    float2 safeRes = max(resolutionAndTime.xy, float2(1.0, 1.0));
    float timeSec = resolutionAndTime.z;
    float2 uv = fragCoord / safeRes;
    float maxDim = max(safeRes.x, safeRes.y);

    float w1 = sin(uv.y * 3.1 + timeSec * 0.45 + cos(uv.x * 2.3 - timeSec * 0.32));
    float w2 = cos(uv.x * 2.9 - timeSec * 0.38 + sin(uv.y * 2.5 + timeSec * 0.27));
    float2 p = fragCoord + (maxDim * 0.038) * float2(w1, w2);

    float3 rgb = baseColor.rgb;
    rgb = blendOrb(rgb, p, orb0, col0);
    rgb = blendOrb(rgb, p, orb1, col1);
    rgb = blendOrb(rgb, p, orb2, col2);
    rgb = blendOrb(rgb, p, orb3, col3);

    float dither = (ign(fragCoord) - 0.5) * (3.0 / 255.0);
    rgb = saturate(rgb + dither);
    return float4(rgb, 1.0);
}
