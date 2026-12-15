#version 330
#ifdef VULKAN
#extension GL_ARB_separate_shader_objects : require
#define LOC(n) layout(location = n)
#else
#define LOC(n)
#endif

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

layout(std140) uniform AuraOffsets {
    vec4 Offsets[36];
};

LOC(0) in vec3 Position;
LOC(1) in vec4 Color;
LOC(2) in vec2 UV0;
LOC(3) in ivec2 UV1;
LOC(4) in ivec2 UV2;
LOC(5) in vec3 Normal;

LOC(0) out float sphericalVertexDistance;
LOC(1) out float cylindricalVertexDistance;
LOC(2) out vec4 vertexColor;
LOC(4) out vec4 lightMapColor;
LOC(5) out vec4 overlayColor;
LOC(6) out vec2 texCoord0;

void main() {
    vec4 o = Offsets[gl_InstanceID];
    vec3 pos = Position + vec3(o.xy, 0.0);
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    vertexColor = vec4(Color.rgb, Color.a * o.z);
    lightMapColor = vec4(1.0);
    overlayColor = vec4(1.0);
    texCoord0 = UV0;
}
