package com.glasstv.launcher.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.view.Surface

/** The graphics chip's side of a window: something to draw on, and a way to show it. All on one thread. [clear]: what's behind the window can be seen through it. */
class Screen(private val clear: Boolean = false) {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    /** Something to stand on while there's no window. */
    private var nowhere: EGLSurface = EGL14.EGL_NO_SURFACE

    val ready get() = surface != EGL14.EGL_NO_SURFACE

    /** True if everything that was on the chip has to be made again. */
    private fun start(): Boolean {
        if (context != EGL14.EGL_NO_CONTEXT) return false
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val v = IntArray(2); check(EGL14.eglInitialize(display, v, 0, v, 1)) { "no display" }
        // Exactly eight bits of each color, and of how see-through it is where it has to be.
        val found = arrayOfNulls<EGLConfig>(64); val n = IntArray(1); val alpha = if (clear) 8 else 0
        val want = intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, alpha, EGL14.EGL_DEPTH_SIZE, 0, EGL14.EGL_STENCIL_SIZE, 0, EGL14.EGL_NONE)
        check(EGL14.eglChooseConfig(display, want, 0, found, 0, if (clear) 64 else 1, n, 0) && n[0] > 0) { "no OpenGL ES 3" }
        fun bits(c: EGLConfig?, what: Int): Int { val v = IntArray(1); EGL14.eglGetConfigAttrib(display, c, what, v, 0); return v[0] }
        config = if (clear) found.take(n[0]).firstOrNull { bits(it, EGL14.EGL_RED_SIZE) == 8 && bits(it, EGL14.EGL_ALPHA_SIZE) == 8 } ?: found[0] else found[0]
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0); check(context != EGL14.EGL_NO_CONTEXT) { "no context" }
        nowhere = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        return true
    }

    /** Draws on [window] from now on. True if the chip has nothing on it yet. */
    fun open(window: Surface): Boolean {
        val new = start(); close(); surface = EGL14.eglCreateWindowSurface(display, config, window, intArrayOf(EGL14.EGL_NONE), 0)
        check(surface != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, surface, surface, context)) { "no surface" }
        EGL14.eglSwapInterval(display, 1); return new
    }

    /** The window's going. What's on the chip stays. */
    fun close() { if (surface == EGL14.EGL_NO_SURFACE) return; EGL14.eglMakeCurrent(display, nowhere, nowhere, context); EGL14.eglDestroySurface(display, surface); surface = EGL14.EGL_NO_SURFACE }

    /** Shows what's been drawn. False if the chip has lost everything, and it's to be started again. */
    fun show(): Boolean {
        if (EGL14.eglSwapBuffers(display, surface)) return true
        val e = EGL14.eglGetError(); if (e == EGL14.EGL_CONTEXT_LOST) { close(); EGL14.eglDestroyContext(display, context); context = EGL14.EGL_NO_CONTEXT; return false }
        return true
    }

    fun end() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        close(); EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (nowhere != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, nowhere); if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        nowhere = EGL14.EGL_NO_SURFACE; context = EGL14.EGL_NO_CONTEXT
    }
}
