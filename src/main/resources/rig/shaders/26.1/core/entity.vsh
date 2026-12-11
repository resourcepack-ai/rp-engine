#version 450
#extension GL_KHR_shader_subgroup_quad: enable
#extension GL_KHR_shader_subgroup_basic: enable
#extension GL_KHR_shader_subgroup_shuffle: enable
#extension GL_KHR_shader_subgroup_ballot: enable

// 26.2 validates shader-declared uniforms against the pipeline: variants with
// NO_CARDINAL_LIGHTING (energy_swirl, eyes, ...) do not provide the Lighting
// UBO, so light.glsl (which declares it) must be compiled out there — same
// guard vanilla 26.2 uses.
#if defined(PER_FACE_LIGHTING) || !defined(NO_CARDINAL_LIGHTING)
#moj_import <minecraft:light.glsl>
#endif
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:globals.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform sampler2D Sampler0;
#ifndef NO_OVERLAY
uniform sampler2D Sampler1;
#endif
#ifndef EMISSIVE
uniform sampler2D Sampler2;
#endif

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
#ifdef PER_FACE_LIGHTING
out vec4 vertexPerFaceColorBack;
out vec4 vertexPerFaceColorFront;
#else
out vec4 vertexColor;
#endif

out vec4 lightColor;
out vec4 overlayColor;
out vec2 texCoord;
// texCoord2 is written by objmc_main.glsl's animated-texture path (issue #9).
// entity.fsh deliberately ignores it (entity frames hard-step, no GPU fade),
// but the varying must be declared so the shared include compiles here.
out vec2 texCoord2;
out vec3 Pos;
out float transition;

flat out int isCustom;
flat out int isGUI;
flat out int isHand;
flat out int noshadow;

// rpai-rig: an emote rig drawn from a player's own skin. Each bone is a player
// head; rigPart says which part of the body this one stands in for (0 for
// anything that is not a rig bone) and rigHeadUV is the head's own UV, which
// the fragment shader turns into that part's place on the skin.
flat out int rigPart;
out vec2 rigHeadUV;

#moj_import <objmc_tools.glsl>

void main() {
    Pos = Position;
    texCoord = UV0;

    // rpai-rig: a bone says which part it is by standing a whole number of
    // 1024 blocks above or below where it is drawn. Only in the world (a
    // perspective projection, fog on) and only on a 64x64 texture, which a
    // player's skin always is.
    rigPart = 0;
    rigHeadUV = UV0;
    {
        ivec2 rigSheet = textureSize(Sampler0, 0);
        if (abs(ProjMat[2][3]) > 10e-6 && rigSheet.x == 64 && rigSheet.y == 64
                && FogRenderDistanceEnd > FogRenderDistanceStart) {
            float rigStep = floor((Pos.y + 512.0) / 1024.0);
            if (rigStep != 0.0 && abs(rigStep) <= 10.0) {
                rigPart = rigStep > 0.0 ? int(rigStep) * 2 - 1 : int(-rigStep) * 2;
                Pos.y -= 1024.0 * rigStep;
            }
        }
    }
    lightColor = vec4(1);
    overlayColor = vec4(1);
#ifndef NO_OVERLAY
    overlayColor = texelFetch(Sampler1, UV1, 0);
#endif
#ifdef PER_FACE_LIGHTING
    vec2 light = minecraft_compute_light(Light0_Direction, Light1_Direction, Normal);
    vertexPerFaceColorBack = minecraft_mix_light_separate(-light, Color);
    vertexPerFaceColorFront = minecraft_mix_light_separate(light, Color);
#elif defined(NO_CARDINAL_LIGHTING)
    vertexColor = Color;
#else
    vertexColor = minecraft_mix_light(Light0_Direction, Light1_Direction, Normal, Color);
#endif
#ifndef EMISSIVE
    lightColor = texture(Sampler2, vec2(UV2 / 16) / vec2(textureSize(Sampler2, 0)));
#endif
#ifdef APPLY_TEXTURE_MATRIX
    texCoord = (TextureMat * vec4(UV0, 0.0, 1.0)).xy;
#endif

    //objmc
    #define ENTITY
    #moj_import <objmc_main.glsl>

    gl_Position = ProjMat * ModelViewMat * vec4(Pos, 1.0);

    sphericalVertexDistance = fog_spherical_distance(Pos);
    cylindricalVertexDistance = fog_cylindrical_distance(Pos);

}
