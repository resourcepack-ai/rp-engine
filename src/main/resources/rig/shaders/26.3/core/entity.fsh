#version 450
#extension GL_ARB_separate_shader_objects : require

// 26.3's entity fragment shader with obj³'s lighting in it. The varyings are
// entity.vsh's, location for location. Vanilla's order is kept: the face
// colour first (objmc_light.glsl), then overlay, lightmap, glint, the OIT
// accumulation and fog (calculateFinalColor); the alpha-only OIT variant
// writes no colour at all.
#ifdef GLINT
#include <minecraft:globals.glsl>
#endif
#include <minecraft:fog.glsl>
// Guarded like entity.vsh: NO_CARDINAL_LIGHTING pipelines have no Lighting UBO.
#if defined(PER_FACE_LIGHTING) || !defined(NO_CARDINAL_LIGHTING)
#include <minecraft:light.glsl>
#endif
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:oit.glsl>

uniform sampler2D Sampler0;

#ifdef DISSOLVE
uniform sampler2D DissolveMaskSampler;
#endif

#ifdef GLINT
uniform sampler2D GlintSampler;
#endif

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
#ifdef PER_FACE_LIGHTING
layout(location = 2) in vec4 vertexPerFaceColorBack;
layout(location = 3) in vec4 vertexPerFaceColorFront;
#else
layout(location = 2) in vec4 vertexColor;
#endif

layout(location = 4) in vec4 lightColor;
layout(location = 5) in vec4 overlayColor;
layout(location = 6) in vec2 texCoord;
#ifdef GLINT
layout(location = 7) in vec2 texCoordGlint;
#endif

layout(location = 8) in vec2 texCoord2;   // next animated-texture frame (armor/entity cross-fade)
layout(location = 9) in vec3 Pos;
layout(location = 10) in float transition;
layout(location = 11) flat in int isCustom;
layout(location = 12) flat in int isGUI;
layout(location = 13) flat in int isHand;
layout(location = 14) flat in int noshadow;

// rpai-rig: see entity.vsh.
layout(location = 15) flat in int rigPart;
layout(location = 16) in vec2 rigHeadUV;

// Where each limb's box is unwrapped on the skin: the inner layer, then the
// outer one. Body, right arm, left arm, right leg, left leg.
const vec2[] rigOrigins = vec2[](
    vec2(16.0, 16.0), vec2(16.0, 32.0),
    vec2(40.0, 16.0), vec2(40.0, 32.0),
    vec2(32.0, 48.0), vec2(48.0, 48.0),
    vec2(0.0, 16.0), vec2(0.0, 32.0),
    vec2(16.0, 48.0), vec2(0.0, 48.0)
);

// The skin UV a pixel of a rig bone draws. A bone is a head, so the pixel
// arrives with the head's UV: which face of the head's box it is on, and how
// far across that face. The same face of the limb's box, the same way across.
//
// Parts: 1 body; 2-5 the legs' upper halves then lower halves (right, left);
// 6-9 the wide arms' upper then lower halves, 10-13 the slim arms'; 14-15 the
// whole legs; 16-17 the whole wide arms, 18-19 the whole slim ones; 20 the
// head.
// 1 is mapped, 0 is not a rig bone, -1 is a rig pixel with nothing to draw.
// under is the inner layer's pixel behind a pixel of an outer layer, or
// negative where there is none.
int rig_map(out vec2 uv, out vec2 under) {
    uv = texCoord;
    under = vec2(-1.0);
    if (rigPart == 0) return 0;
    // A baked bone has no inside: the game draws a head from both sides, and
    // a wearer in first person would look at the back of their own face.
    if (!gl_FrontFacing) return -1;
    // The head is drawn as the head it is.
    if (rigPart == 20) {
        // The hat is the right half of the head's strip, the face the left.
        if (texCoord.x >= 0.5 && texCoord.y < 0.25) under = texCoord - vec2(0.5, 0.0);
        return 0;
    }

    vec2 px = rigHeadUV * 64.0;
    int layer = px.x >= 32.0 ? 1 : 0;
    px.x -= 32.0 * float(layer);
    ivec2 cell = ivec2(floor(px / 8.0));
    int face; // 0 top, 1 bottom, 2 right, 3 front, 4 left, 5 back
    if (cell.y == 0) {
        face = cell.x - 1;
        if (face < 0 || face > 1) return -1;
    } else if (cell.y == 1 && cell.x >= 0 && cell.x <= 3) {
        face = cell.x + 2;
    } else {
        return -1;
    }
    vec2 at = (px - vec2(cell) * 8.0) / 8.0;

    int limb = 0;
    int cut = 0; // 0 the whole limb, 1 its upper half, 2 its lower half
    float w = 4.0;
    if (rigPart == 1) {
        w = 8.0;
    } else if (rigPart <= 5) {
        limb = 3 + (rigPart - 2) % 2;
        cut = 1 + (rigPart - 2) / 2;
    } else if (rigPart <= 13) {
        int q = rigPart - 6;
        limb = 1 + q % 2;
        cut = 1 + (q / 2) % 2;
        if (q >= 4) w = 3.0;
    } else if (rigPart <= 15) {
        limb = 3 + (rigPart - 14);
    } else if (rigPart <= 19) {
        int q = rigPart - 16;
        limb = 1 + q % 2;
        if (q >= 2) w = 3.0;
    } else {
        return -1;
    }

    const float h = 12.0;
    const float d = 4.0;
    vec2 o = rigOrigins[limb * 2 + layer];
    float r0 = cut == 2 ? 6.0 : 0.0;
    float r1 = cut == 1 ? 6.0 : h;
    vec4 rect; // x, y, width, height on the sheet
    if (face == 0) {
        // The top of a lower half is a cut, not the limb's top: the row of
        // the front it was cut along, stretched over it.
        rect = r0 > 0.0 ? vec4(o.x + d, o.y + d + r0, w, 1.0) : vec4(o.x + d, o.y, w, d);
    } else if (face == 1) {
        rect = r1 < h ? vec4(o.x + d, o.y + d + r1 - 1.0, w, 1.0) : vec4(o.x + d + w, o.y, w, d);
    } else {
        float x = face == 2 ? o.x : face == 3 ? o.x + d : face == 4 ? o.x + d + w : o.x + d + w + d;
        float across = (face == 2 || face == 4) ? d : w;
        rect = vec4(x, o.y + d + r0, across, r1 - r0);
    }
    uv = (rect.xy + at * rect.zw) / 64.0;
    if (layer == 1) under = uv - (o - rigOrigins[limb * 2]) / 64.0;
    return 1;
}

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

vec4 calculateFinalColor(vec4 color, bool lit) {
    #ifndef NO_OVERLAY
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    #endif

    // White on an EMISSIVE variant; a custom face with noshadow is unlit.
    if (lit) color *= lightColor;

    #ifdef GLINT
    vec4 glintColor = GlintAlpha * texture(GlintSampler, texCoordGlint);
    // Matches BlendFuntion.GLINT
    color.rgb += glintColor.rgb * glintColor.rgb;
    #endif

    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    vec4 fogColor = vec4(FogColor.rgb * color.a, FogColor.a);
    #else
    vec4 fogColor = FogColor;
    #endif

    return apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, fogColor);
}

void main() {
    // objmc debug bypass (isCustom == 2 flag set in vertex shader)
    if (isCustom == 2) {
        #ifndef OIT_ALPHA_ONLY
        fragColor = vec4(overlayColor.rgb, 1.0);
        #endif
        return;
    }

    // Animated-texture cross-fade: transition > 0 only when the armour path set
    // texCoord2 and a fade; otherwise a plain sample.
    vec4 color = transition > 0.0
        ? mix(texture(Sampler0, texCoord), texture(Sampler0, texCoord2), transition)
        : texture(Sampler0, texCoord);

    // rpai-rig: a rig bone draws its own part of the skin, and nothing where
    // the skin has nothing (an outer layer is mostly empty).
    vec2 rigUV;
    vec2 rigUnder;
    int rigMapped = rig_map(rigUV, rigUnder);
    if (rigMapped != 0) {
        if (rigMapped < 0) discard;
        color = texture(Sampler0, rigUV);
        if (color.a <= 0.0) discard;
    }
    // A partly see-through pixel of an outer layer (the lens of a pair of
    // glasses) is drawn here over the inner layer's pixel behind it, solid.
    // Blended by the game it depends on the inner layer being drawn first,
    // and the game orders a see-through model's faces by how far they are
    // from the camera: a bone stands thousands of blocks off (its part
    // number), so the two layers of one face tie and swap from frame to
    // frame, and the lens drawn first leaves a hole through the head.
    if (rigUnder.x >= 0.0 && color.a >= 0.1 && color.a < 1.0) {
        color = vec4(mix(texture(Sampler0, rigUnder).rgb, color.rgb, color.a), 1.0);
    }

    #ifdef OIT_ADDITIVE
    color.a = min(0.99, color.a);
    #endif

    #ifdef ALPHA_CUTOUT
    if (color.a < ALPHA_CUTOUT) {
        discard;
    }
    #endif

    #ifdef PER_FACE_LIGHTING
    vec4 faceVertexColor = gl_FrontFacing ? vertexPerFaceColorFront : vertexPerFaceColorBack;
    #else
    vec4 faceVertexColor = vertexColor;
    #endif

    #ifdef DISSOLVE
    if (faceVertexColor.a < texture(DissolveMaskSampler, texCoord).a) {
        discard;
    }
    // The dissolve effect entirely replaces translucency
    faceVertexColor.a = 1.0;
    #endif

    //custom lighting
    #define ENTITY
    #include <minecraft:objmc_light.glsl>

    #ifdef GLINT
    color.a = max(color.a, GlintAlpha);
    #endif

    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    fragColor = calculateFinalColor(color, isCustom == 0 || noshadow == 0);
    #endif
}
