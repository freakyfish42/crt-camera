package com.freakyfish.crtcamera.video

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class GlProgram(vertex: String, fragment: String) {
    private val id = GLES30.glCreateProgram()
    private val locations = HashMap<String, Int>()

    init {
        val shaders = listOf(compile(GLES30.GL_VERTEX_SHADER, vertex), compile(GLES30.GL_FRAGMENT_SHADER, fragment))
        shaders.forEach { GLES30.glAttachShader(id, it) }
        GLES30.glBindAttribLocation(id, 0, "aPosition")
        GLES30.glLinkProgram(id)
        val status = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { "Shader link: ${GLES30.glGetProgramInfoLog(id)}" }
        shaders.forEach { GLES30.glDeleteShader(it) }
    }

    fun use() = GLES30.glUseProgram(id)

    /** -1 when the shader doesn't use the name, which OpenGL then ignores. */
    fun at(name: String): Int = locations.getOrPut(name) { GLES30.glGetUniformLocation(id, name) }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "Shader compile: ${GLES30.glGetShaderInfoLog(shader)}" }
        return shader
    }
}

/** A picture to draw on and read back or sample. [precise] stores 10 bits per color, for steps in between. */
internal class GlPicture(val width: Int, val height: Int, precise: Boolean) {
    val texture: Int
    val framebuffer: Int

    init {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, if (precise) GLES30.GL_RGB10_A2 else GLES30.GL_RGBA8, width, height)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glGenFramebuffers(1, ids, 0)
        framebuffer = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, framebuffer)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0,
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "Can't draw a ${width}x$height picture" }
    }

    fun delete() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }
}

/** Fetches the pixels of a picture without making the GL thread wait for the drawing to end. */
internal class PixelReadback(private val picture: GlPicture) {
    private val size = picture.width * picture.height * 4
    private val buffer = IntArray(1)
    private val fence: Long

    init {
        GLES30.glGenBuffers(1, buffer, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer[0])
        GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, size, null, GLES30.GL_STREAM_READ)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, picture.framebuffer)
        GLES30.glReadPixels(0, 0, picture.width, picture.height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        GLES30.glFlush()
    }

    val ready: Boolean
        get() = GLES30.glClientWaitSync(fence, 0, 0) != GLES30.GL_TIMEOUT_EXPIRED

    /** The bytes are only valid during [use]. Gives null when the pixels could not be fetched. */
    fun <T> read(use: (ByteBuffer) -> T): T? {
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, buffer[0])
        try {
            val mapped = GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, size, GLES30.GL_MAP_READ_BIT)
            val result = (mapped as? ByteBuffer)?.let { use(it.order(ByteOrder.nativeOrder())) }
            GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
            return result
        } finally {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        }
    }

    fun delete() {
        GLES30.glDeleteSync(fence)
        GLES30.glDeleteBuffers(1, buffer, 0)
    }
}
