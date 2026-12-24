package com.freakyfish.crtcamera.video

import android.opengl.GLES11Ext
import android.opengl.GLES30
import com.freakyfish.crtcamera.Look
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Draws the latest camera frame with the chosen look. Every method must be called on the GL thread. */
internal class FrameRenderer {
    val cameraTexture: Int

    private val reduceCamera = GlProgram(Shaders.VERTEX, Shaders.REDUCE)
    private val blurCamera = GlProgram(Shaders.VERTEX, Shaders.BLUR_CAMERA)
    private val blurImage = GlProgram(Shaders.VERTEX, Shaders.BLUR_IMAGE)
    private val finalCamera = GlProgram(Shaders.VERTEX, Shaders.FINAL_CAMERA)
    private val finalImage = GlProgram(Shaders.VERTEX, Shaders.FINAL_IMAGE)
    private val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)).apply { rewind() }

    private var width = 1
    private var height = 1
    private var look = Look()
    private var color = ColorSettings(look)
    /** By column; null leaves the camera's colors as they are. */
    var screenMatrix: FloatArray? = null
    private var detail = DetailSettings(look, width, height)
    private var camera = TextureMatrix.split(TextureMatrix.FLIP_VERTICAL)
    private var reduced: GlPicture? = null
    private var rows: GlPicture? = null
    private var blurred: GlPicture? = null

    /** The blur is shared by everything drawn from one camera frame. */
    private var blurReady = false

    /** From the picture as shown on the phone to the landscape one. */
    val upright: FloatArray get() = camera.upright

    /** True when the phone shows the landscape picture on its side. */
    val sideways: Boolean get() = camera.clockwiseDegrees % 180 != 0

    init {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        cameraTexture = ids[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        val target = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, corners)
    }

    fun setInputSize(width: Int, height: Int) {
        this.width = width
        this.height = height
        detail = DetailSettings(look, width, height)
        blurReady = false
    }

    fun setLook(look: Look) {
        this.look = look
        color = ColorSettings(look)
        detail = DetailSettings(look, width, height)
        blurReady = false
    }

    /** Call after each new camera frame, with the matrix of its SurfaceTexture. */
    fun onFrame(surfaceTextureMatrix: FloatArray) {
        camera = TextureMatrix.split(surfaceTextureMatrix)
        blurReady = false
    }

    /**
     * Draws on the current surface, or on [framebuffer]. [view] goes from the drawn picture to the landscape one.
     * With [plain], the look and the screen's colors are left out.
     */
    fun draw(view: FloatArray, viewport: Viewport, framebuffer: Int = 0, peaking: Boolean = false, plain: Boolean = false) {
        val blur = detail.blur && !plain
        if (blur && !blurReady) drawBlur()
        val fromCamera = TextureMatrix.multiply(camera.sensor, view)
        val image = if (blur) view else fromCamera
        val program = if (blur) finalImage else finalCamera
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        program.use()
        GLES30.glUniform1i(program.at("uCamera"), 0)
        bindImage(program, if (blur) blurred else null)
        GLES30.glUniformMatrix4fv(program.at("uImageMatrix"), 1, false, image, 0)
        GLES30.glUniformMatrix4fv(program.at("uCameraMatrix"), 1, false, fromCamera, 0)

        // Reading only one spot of the input for each pixel of a much smaller picture would add moiré of its own.
        val across = TextureMatrix.step(view, 1f / viewport.width, 0f)
        val inputPixels = abs(across[0]) * width + abs(across[1]) * height
        GLES30.glUniform1i(program.at("uShrink"), if (inputPixels > 1.2f && !plain) 1 else 0)
        val quarterX = 0.25f / viewport.width
        val quarterY = 0.25f / viewport.height
        GLES30.glUniform2fv(program.at("uShrinkA"), 1, TextureMatrix.step(image, quarterX, quarterY), 0)
        GLES30.glUniform2fv(program.at("uShrinkB"), 1, TextureMatrix.step(image, quarterX, -quarterY), 0)

        // Steps are in input pixels along the landscape picture, whichever way that is drawn.
        val base = if (blur) TextureMatrix.IDENTITY else camera.sensor
        GLES30.glUniform1f(program.at("uDetail"), if (plain) 0f else detail.detail)
        GLES30.glUniform2fv(program.at("uDetailX"), 1, TextureMatrix.step(base, detail.detailRadius / width, 0f), 0)
        GLES30.glUniform2fv(program.at("uDetailY"), 1, TextureMatrix.step(base, 0f, detail.detailRadius / height), 0)
        GLES30.glUniform1i(program.at("uPeaking"), if (peaking) 1 else 0)
        val peakStep = maxOf(1f, height / 1080f)
        GLES30.glUniform2fv(program.at("uPeakX"), 1, TextureMatrix.step(camera.sensor, peakStep / width, 0f), 0)
        GLES30.glUniform2fv(program.at("uPeakY"), 1, TextureMatrix.step(camera.sensor, 0f, peakStep / height), 0)

        val screen = screenMatrix.takeUnless { plain }
        GLES30.glUniform1i(program.at("uScreen"), if (screen != null) 1 else 0)
        if (screen != null) GLES30.glUniformMatrix3fv(program.at("uScreenMatrix"), 1, false, screen, 0)
        GLES30.glUniform1i(program.at("uColor"), if (color.neutral || plain) 0 else 1)
        GLES30.glUniform3fv(program.at("uGain"), 1, color.gain, 0)
        GLES30.glUniform1f(program.at("uExponent"), color.exponent)
        GLES30.glUniform1f(program.at("uContrast"), color.contrast)
        GLES30.glUniformMatrix3fv(program.at("uMatrix"), 1, false, color.matrix, 0)
        GLES30.glUniform3fv(program.at("uOffset"), 1, color.offset, 0)

        // The whole surface is cleared, for the borders and because it saves loading its old picture.
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glViewport(viewport.x, viewport.y, viewport.width, viewport.height)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun drawBlur() {
        val stepX = 1f / detail.sourceWidth
        val stepY = 1f / detail.sourceHeight
        val rows = picture(rows, detail.blurWidth, detail.sourceHeight).also { rows = it }
        val blurred = picture(blurred, detail.blurWidth, detail.blurHeight).also { blurred = it }
        if (detail.reduce) {
            val reduced = picture(reduced, detail.sourceWidth, detail.sourceHeight).also { reduced = it }
            drawReduced(reduced)
            drawBlur(blurImage, reduced, TextureMatrix.IDENTITY, floatArrayOf(stepX, 0f), rows)
        } else {
            drawBlur(blurCamera, null, camera.sensor, TextureMatrix.step(camera.sensor, stepX, 0f), rows)
        }
        drawBlur(blurImage, rows, TextureMatrix.IDENTITY, floatArrayOf(0f, stepY), blurred)
        blurReady = true
    }

    private fun drawReduced(to: GlPicture) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, to.framebuffer)
        reduceCamera.use()
        bindImage(reduceCamera, null)
        GLES30.glUniformMatrix4fv(reduceCamera.at("uImageMatrix"), 1, false, camera.sensor, 0)
        val quarterX = 0.25f / to.width
        val quarterY = 0.25f / to.height
        GLES30.glUniform2fv(reduceCamera.at("uStepA"), 1, TextureMatrix.step(camera.sensor, quarterX, quarterY), 0)
        GLES30.glUniform2fv(reduceCamera.at("uStepB"), 1, TextureMatrix.step(camera.sensor, quarterX, -quarterY), 0)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glViewport(0, 0, to.width, to.height)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawBlur(program: GlProgram, from: GlPicture?, matrix: FloatArray, step: FloatArray, to: GlPicture) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, to.framebuffer)
        program.use()
        bindImage(program, from)
        GLES30.glUniformMatrix4fv(program.at("uImageMatrix"), 1, false, matrix, 0)
        GLES30.glUniform2fv(program.at("uStep"), 1, step, 0)
        val taps = detail.taps
        GLES30.glUniform1i(program.at("uCount"), taps.offsets.size)
        GLES30.glUniform1fv(program.at("uOffsets"), taps.offsets.size, taps.offsets, 0)
        GLES30.glUniform1fv(program.at("uWeights"), taps.weights.size, taps.weights, 0)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glViewport(0, 0, to.width, to.height)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** The camera texture stays on unit 0; null picks it. */
    private fun bindImage(program: GlProgram, picture: GlPicture?) {
        GLES30.glUniform1i(program.at("uImage"), if (picture == null) 0 else 1)
        if (picture == null) return
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, picture.texture)
        // SurfaceTexture puts each new frame on the active unit.
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun picture(old: GlPicture?, width: Int, height: Int): GlPicture {
        if (old != null && old.width == width && old.height == height) return old
        old?.delete()
        return GlPicture(width, height, precise = true)
    }
}
