#version 330
#ifdef VULKAN
#extension GL_ARB_separate_shader_objects : require
#define LOC(n) layout(location = n)
#else
#define LOC(n)
#endif

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

LOC(0) in float sphericalVertexDistance;
LOC(1) in float cylindricalVertexDistance;
LOC(2) in vec4 vertexColor;
LOC(4) in vec4 lightMapColor;
LOC(5) in vec4 overlayColor;
LOC(6) in vec2 texCoord0;

LOC(0) out vec4 fragColor;

void main() {
    float a = texture(Sampler0, texCoord0).a;
    if (a < 0.1) {
        discard;
    }
    fragColor = vertexColor * ColorModulator;
}
