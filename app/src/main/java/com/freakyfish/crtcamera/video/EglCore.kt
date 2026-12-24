package com.freakyfish.crtcamera.video

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.EGLSurface

/** The OpenGL ES 3 context of one thread. Every method must be called on that thread. */
internal class EglCore {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: android.opengl.EGLContext

    /** Keeps the context usable when there is nothing on screen. */
    private val offscreen: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL did not start" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGLExt.EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0) { "No EGL config" }
        config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "No OpenGL ES 3 context" }
        offscreen = EGL14.eglCreatePbufferSurface(
            display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        makeOffscreenCurrent()
    }

    /**
     * [window] is a Surface or SurfaceTexture. With [waitForRoom], a swap waits until the consumer has room
     * for the picture; without it, a picture that was not shown yet is replaced.
     */
    fun createWindow(window: Any, waitForRoom: Boolean): EGLSurface {
        val surface = EGL14.eglCreateWindowSurface(display, config, window, intArrayOf(EGL14.EGL_NONE), 0)
        check(surface != null && surface != EGL14.EGL_NO_SURFACE) { "No surface to draw on: ${EGL14.eglGetError()}" }
        try {
            makeCurrent(surface)
        } catch (e: IllegalStateException) {
            destroy(surface)
            throw e
        }
        EGL14.eglSwapInterval(display, if (waitForRoom) 1 else 0)
        return surface
    }

    fun makeCurrent(surface: EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "Can't draw: ${EGL14.eglGetError()}" }
    }

    fun makeOffscreenCurrent() = makeCurrent(offscreen)

    /** Never throws, because it is also used to clean up after the graphics have failed. */
    fun destroy(surface: EGLSurface) {
        if (!EGL14.eglMakeCurrent(display, offscreen, offscreen, context)) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
        EGL14.eglDestroySurface(display, surface)
    }

    fun setPresentationTime(surface: EGLSurface, timeNs: Long) {
        EGLExt.eglPresentationTimeANDROID(display, surface, timeNs)
    }

    /** False when only this surface has failed. Throws when all drawing has. */
    fun swap(surface: EGLSurface): Boolean {
        if (EGL14.eglSwapBuffers(display, surface)) return true
        check(EGL14.eglGetError() != EGL14.EGL_CONTEXT_LOST) { "The OpenGL context is lost" }
        return false
    }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, offscreen)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        // The display is shared with the rest of the app, so it is not terminated.
    }
}
