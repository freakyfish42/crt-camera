package com.freakyfish.crtcamera.video

/** Written in GLSL ES 1.00, because reading the camera texture from 3.00 needs an extension that is optional. */
internal object Shaders {
    const val VERTEX = """
attribute vec2 aPosition;
uniform mat4 uImageMatrix;
uniform mat4 uCameraMatrix;
varying vec2 vImage;
varying vec2 vCamera;
void main() {
    vec4 p = vec4(aPosition, 0.0, 1.0);
    vImage = (uImageMatrix * p).xy;
    vCamera = (uCameraMatrix * p).xy;
    gl_Position = vec4(aPosition * 2.0 - 1.0, 0.0, 1.0);
}
"""

    private const val CAMERA_HEADER = """#extension GL_OES_EGL_image_external : require
precision highp float;
#define IMAGE samplerExternalOES
"""
    private const val IMAGE_HEADER = """#extension GL_OES_EGL_image_external : require
precision highp float;
#define IMAGE sampler2D
"""

    /**
     * One direction of the blur. It averages squared values, close to linear light, so that blended scanlines
     * keep the brightness the eye sees from a distance.
     */
    private const val BLUR = """
uniform IMAGE uImage;
uniform vec2 uStep;
uniform int uCount;
uniform float uOffsets[${Taps.MAX}];
uniform float uWeights[${Taps.MAX}];
varying vec2 vImage;
void main() {
    vec3 sum = vec3(0.0);
    for (int i = 0; i < ${Taps.MAX}; i++) {
        if (i >= uCount) break;
        vec3 a = texture2D(uImage, vImage + uOffsets[i] * uStep).rgb;
        vec3 b = texture2D(uImage, vImage - uOffsets[i] * uStep).rgb;
        sum += uWeights[i] * (a * a + b * b);
    }
    gl_FragColor = vec4(sqrt(sum), 1.0);
}
"""

    /** Halves the camera picture. Each of the four pixels is squared before averaging, as in the blur. */
    const val REDUCE = CAMERA_HEADER + """
uniform IMAGE uImage;
uniform vec2 uStepA;
uniform vec2 uStepB;
varying vec2 vImage;
vec3 squared(vec2 p) { vec3 c = texture2D(uImage, p).rgb; return c * c; }
void main() {
    gl_FragColor = vec4(sqrt(0.25 * (squared(vImage + uStepA) + squared(vImage - uStepA)
        + squared(vImage + uStepB) + squared(vImage - uStepB))), 1.0);
}
"""

    private const val FINAL = """
uniform IMAGE uImage;
uniform samplerExternalOES uCamera;
uniform bool uShrink;
uniform vec2 uShrinkA;
uniform vec2 uShrinkB;
uniform float uDetail;
uniform vec2 uDetailX;
uniform vec2 uDetailY;
uniform bool uScreen;
uniform mat3 uScreenMatrix;
uniform bool uColor;
uniform vec3 uGain;
uniform float uExponent;
uniform float uContrast;
uniform mat3 uMatrix;
uniform vec3 uOffset;
uniform bool uPeaking;
uniform vec2 uPeakX;
uniform vec2 uPeakY;
varying vec2 vImage;
varying vec2 vCamera;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

vec3 image(vec2 p) { return texture2D(uImage, p).rgb; }
vec3 squared(vec2 p) { vec3 c = image(p); return c * c; }
float camera(vec2 p) { return dot(texture2D(uCamera, p).rgb, LUMA); }

void main() {
    vec3 c = uShrink
        ? sqrt(0.25 * (squared(vImage + uShrinkA) + squared(vImage - uShrinkA)
            + squared(vImage + uShrinkB) + squared(vImage - uShrinkB)))
        : image(vImage);
    if (uDetail != 0.0) {
        vec2 a = 0.7071 * (uDetailX + uDetailY);
        vec2 b = 0.7071 * (uDetailX - uDetailY);
        vec3 around = 0.125 * (
            image(vImage + uDetailX) + image(vImage - uDetailX) + image(vImage + uDetailY) + image(vImage - uDetailY)
            + image(vImage + a) + image(vImage - a) + image(vImage + b) + image(vImage - b));
        c = clamp(c + uDetail * dot(c - around, LUMA), 0.0, 1.0);
    }
    if (uScreen) {
        c = clamp(uScreenMatrix * pow(max(c, vec3(0.0)), vec3(2.2)), 0.0, 1.0);
        c = pow(c, vec3(1.0 / 2.2));
    }
    if (uColor) {
        c = pow(clamp(c * uGain, 0.0, 1.0), vec3(uExponent));
        c = uContrast > 0.0
            ? mix(c, c * c * (3.0 - 2.0 * c), uContrast)
            : mix(c, vec3(0.5), -0.6 * uContrast);
        c = clamp(uMatrix * c + uOffset, 0.0, 1.0);
    }
    if (uPeaking) {
        float middle = 2.0 * camera(vCamera);
        float x = abs(middle - camera(vCamera + uPeakX) - camera(vCamera - uPeakX));
        float y = abs(middle - camera(vCamera + uPeakY) - camera(vCamera - uPeakY));
        c = mix(c, vec3(0.1, 1.0, 0.2), smoothstep(0.08, 0.2, max(x, y)));
    }
    gl_FragColor = vec4(c, 1.0);
}
"""

    const val BLUR_CAMERA = CAMERA_HEADER + BLUR
    const val BLUR_IMAGE = IMAGE_HEADER + BLUR
    const val FINAL_CAMERA = CAMERA_HEADER + FINAL
    const val FINAL_IMAGE = IMAGE_HEADER + FINAL
}
