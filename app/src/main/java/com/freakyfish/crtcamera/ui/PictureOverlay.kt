package com.freakyfish.crtcamera.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.freakyfish.crtcamera.Guide
import com.freakyfish.crtcamera.R
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Lies over the picture: takes taps to focus and draws the focus ring, the framing guide, a level and the
 * red outline of a recording. None of it gets into videos or photos.
 */
internal class PictureOverlay(context: Context, private val onFocus: (Float, Float) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var picture = Box(0, 0, 0, 0)
    private var inSight = picture
    private var rotation = 0

    private var guide = Guide.NONE
    private var recording = false
    private var focusPoint: FocusPoint? = null
    private var ringAlpha = 0f
    /** 1 at rest; larger while the ring closes in on the spot. */
    private var ringSize = 1f
    private var ringAnimator: ValueAnimator? = null
    private val fadeRing = Runnable { animateRing(ringAlpha, 0f, 1f) }

    private val levelSensor = LevelSensor(context) {
        turn = it
        invalidate()
    }
    /** How far the phone is turned, or null while it lies flat. */
    private var turn: Float? = null
    private var visibleNow = false

    private var downX = 0f
    private var downY = 0f
    private var tap = false

    init {
        contentDescription = context.getString(R.string.focus_picture)
        isFocusable = true
        isClickable = true
    }

    /** [inSight] is the part of the picture that the panel and buttons leave free. */
    fun place(picture: Box, inSight: Box, rotation: Int) {
        if (picture == this.picture && inSight == this.inSight && rotation == this.rotation) return
        this.picture = picture
        this.inSight = inSight
        this.rotation = rotation
        invalidate()
    }

    fun render(state: UiState, enabled: Enabled) {
        if (isEnabled != enabled.touchFocus) isEnabled = enabled.touchFocus
        if (state.recording != recording || state.guide != guide) {
            recording = state.recording
            guide = state.guide
            listen()
            invalidate()
        }
        if (state.focusPoint != focusPoint) {
            val before = focusPoint
            focusPoint = state.focusPoint
            showRing(before, state.focusPoint)
        }
    }

    // region Focus

    private fun showRing(before: FocusPoint?, now: FocusPoint?) {
        removeCallbacks(fadeRing)
        if (now == null) {
            animateRing(ringAlpha, 0f, 1f)
            return
        }
        val moved = before == null || before.x != now.x || before.y != now.y || now.state == FocusState.SEARCHING
        animateRing(1f, 1f, if (moved) 1.35f else 1f)
        // Waiting is not motion, so this doesn't use an animator, which would skip it with animations off.
        if (now.state != FocusState.SEARCHING) postDelayed(fadeRing, RING_STAYS_MS)
    }

    private fun animateRing(fromAlpha: Float, toAlpha: Float, fromSize: Float) {
        ringAnimator?.cancel()
        ringAlpha = fromAlpha
        ringSize = fromSize
        ringAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180
            addUpdateListener {
                val part = it.animatedValue as Float
                ringAlpha = fromAlpha + (toAlpha - fromAlpha) * part
                ringSize = fromSize + (1f - fromSize) * part
                invalidate()
            }
            start()
        }
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                tap = true
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(event.x - downX, event.y - downY) > ViewConfiguration.get(context).scaledTouchSlop) tap = false
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tap = false
            MotionEvent.ACTION_UP ->
                // A long touch is more likely a hand that holds the phone.
                if (tap && event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) {
                    touchInPicture(picture, event.x, event.y)?.let { (x, y) ->
                        super.performClick()
                        onFocus(x, y)
                    }
                }
        }
        return true
    }

    /** From a screen reader or keyboard, which can't point at a spot. */
    @SuppressLint("ClickableViewAccessibility")
    override fun performClick(): Boolean {
        super.performClick()
        if (isEnabled) onFocus(0.5f, 0.5f)
        return true
    }

    // endregion

    // region Level

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleNow = isVisible
        listen()
    }

    override fun onDetachedFromWindow() {
        visibleNow = false
        listen()
        removeCallbacks(fadeRing)
        ringAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun listen() {
        val wanted = visibleNow && guide != Guide.NONE
        levelSensor.listen(wanted)
        if (!wanted) turn = null
    }

    // endregion

    override fun onDraw(canvas: Canvas) {
        when (guide) {
            Guide.NONE -> Unit
            Guide.GRID -> drawGrid(canvas)
            Guide.SCREEN_4_3, Guide.SCREEN_16_9 -> drawScreen(canvas)
        }
        if (guide != Guide.NONE) turn?.let { drawLevel(canvas, tilt(it, rotation)) }
        if (recording) {
            paint.color = Palette.RED
            paint.strokeWidth = dp(4).toFloat()
            val half = paint.strokeWidth / 2
            canvas.drawRect(inSight.left + half, inSight.top + half, inSight.right - half, inSight.bottom - half, paint)
        }
        focusPoint?.let { if (ringAlpha > 0f) drawRing(canvas, it) }
    }

    /** Draws light lines on dark ones, so they show on bright and dark pictures. */
    private inline fun outlined(color: Int, width: Float, alpha: Float, draw: () -> Unit) {
        paint.color = Color.argb((0x90 * alpha).toInt(), 0, 0, 0)
        paint.strokeWidth = width + dp(2)
        draw()
        paint.color = color
        paint.alpha = (Color.alpha(color) * alpha).toInt()
        paint.strokeWidth = width
        draw()
    }

    private fun drawGrid(canvas: Canvas) = outlined(LINE, dp(1).toFloat(), 1f) {
        for (i in 1..2) {
            val x = picture.left + picture.width * i / 3f
            val y = picture.top + picture.height * i / 3f
            canvas.drawLine(x, picture.top.toFloat(), x, picture.bottom.toFloat(), paint)
            canvas.drawLine(picture.left.toFloat(), y, picture.right.toFloat(), y, paint)
        }
    }

    private fun drawScreen(canvas: Canvas) {
        val box = screenGuide(picture, isSideways(rotation), wide = guide == Guide.SCREEN_16_9)
        val inset = dp(2).toFloat()
        outlined(LINE, dp(2).toFloat(), 1f) {
            canvas.drawRoundRect(
                box.left + inset, box.top + inset, box.right - inset, box.bottom - inset, dp(12).toFloat(), dp(12).toFloat(), paint,
            )
        }
    }

    private fun drawLevel(canvas: Canvas, tilt: Float) {
        if (abs(tilt) > 45f) return
        val cx = (picture.left + picture.right) / 2f
        val cy = (picture.top + picture.bottom) / 2f
        val level = abs(tilt) < LEVEL_WITHIN
        val inner = dp(44).toFloat()
        val outer = dp(60).toFloat()
        val count = canvas.save()
        canvas.rotate(-rotation.toFloat(), cx, cy)
        val color = if (level) Palette.ACCENT else Color.WHITE
        outlined(color, dp(2).toFloat(), 1f) {
            canvas.drawLine(cx - outer, cy, cx - inner, cy, paint)
            canvas.drawLine(cx + inner, cy, cx + outer, cy, paint)
            // The line stays on the horizon, so it turns against the phone.
            val angle = Math.toRadians(if (level) 0.0 else -tilt.toDouble())
            val dx = (cos(angle) * dp(38)).toFloat()
            val dy = (sin(angle) * dp(38)).toFloat()
            canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, paint)
        }
        canvas.restoreToCount(count)
    }

    private fun drawRing(canvas: Canvas, point: FocusPoint) {
        val x = picture.left + picture.width * point.x
        val y = picture.top + picture.height * point.y
        val radius = dp(30) * ringSize
        val color = when (point.state) {
            FocusState.SEARCHING -> Color.WHITE
            FocusState.FOCUSED -> Palette.ACCENT
            FocusState.FAILED -> Palette.WARNING
        }
        outlined(color, dp(2).toFloat(), ringAlpha) {
            when (point.state) {
                // An open ring while searching, a closed one when sharp, a crossed one when not.
                FocusState.SEARCHING -> for (i in 0..3) {
                    canvas.drawArc(x - radius, y - radius, x + radius, y + radius, 20f + 90 * i, 50f, false, paint)
                }
                FocusState.FOCUSED -> {
                    canvas.drawCircle(x, y, radius, paint)
                    canvas.drawCircle(x, y, dp(2).toFloat(), paint)
                }
                FocusState.FAILED -> {
                    canvas.drawCircle(x, y, radius, paint)
                    val arm = dp(7)
                    canvas.drawLine(x - arm, y - arm, x + arm, y + arm, paint)
                    canvas.drawLine(x - arm, y + arm, x + arm, y - arm, paint)
                }
            }
        }
    }

    private companion object {
        const val RING_STAYS_MS = 1200L
        const val LEVEL_WITHIN = 0.7f
        const val LINE = 0xD9FFFFFF.toInt()
    }
}

/** Tells how far the phone is turned, only while [listen] is on. */
private class LevelSensor(private val context: Context, private val onTurn: (Float?) -> Unit) : SensorEventListener {
    private var listening = false
    private var right = 0f
    private var up = 0f
    private var first = true
    private var told: Float? = null

    fun listen(on: Boolean) {
        if (on == listening) return
        val sensors = context.getSystemService(SensorManager::class.java) ?: return
        if (on) {
            val sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
            first = true
            told = null
            sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        } else {
            sensors.unregisterListener(this)
        }
        listening = on
    }

    override fun onSensorChanged(event: SensorEvent) {
        val share = if (first) 1f else 0.3f
        first = false
        right += (event.values[0] - right) * share
        up += (event.values[1] - up) * share
        val now = clockwiseTurn(right, up)
        val before = told
        if (now != null && before != null && abs(now - before) < 0.1f || now == null && before == null) return
        told = now
        onTurn(now)
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
}
