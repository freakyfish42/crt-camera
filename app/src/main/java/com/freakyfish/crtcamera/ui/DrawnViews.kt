package com.freakyfish.crtcamera.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.Button
import android.widget.SeekBar
import com.freakyfish.crtcamera.CaptureMode
import com.freakyfish.crtcamera.R
import kotlin.math.roundToInt

/** Red dot for video, white disc for a photo, red square while recording. */
internal class ShutterButton(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var photo = false
    private var recording = false
    /** 0 is a dot, 1 is the stop square. */
    private var square = 0f
    private var animator: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, null)
        describe()
    }

    fun render(mode: CaptureMode, recording: Boolean, enabled: Boolean) {
        enable(enabled)
        val photo = mode == CaptureMode.PHOTO
        if (photo == this.photo && recording == this.recording) return
        this.photo = photo
        if (recording != this.recording) {
            this.recording = recording
            animator?.cancel()
            if (!isLaidOut) {
                square = if (recording) 1f else 0f
                describe()
                return
            }
            animator = ValueAnimator.ofFloat(square, if (recording) 1f else 0f).apply {
                duration = 180
                addUpdateListener { square = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        describe()
        invalidate()
    }

    private fun describe() {
        contentDescription = context.getString(
            when {
                recording -> R.string.shutter_stop
                photo -> R.string.shutter_photo
                else -> R.string.shutter_video
            },
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(cx, cy) - dp(3)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(4).toFloat()
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, radius, paint)

        paint.style = Paint.Style.FILL
        paint.color = if (photo && !recording) Color.WHITE else Palette.RED
        val dot = radius - dp(6)
        val half = dot + (dot * 0.5f - dot) * square
        val corner = half + (dp(5) - half) * square
        canvas.drawRoundRect(cx - half, cy - half, cx + half, cy + half, corner, corner, paint)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }
}

internal class SoundMeter(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lit = 0

    init {
        contentDescription = context.getString(R.string.sound_level)
    }

    fun render(level: Float) {
        val now = (level.coerceIn(0f, 1f) * SEGMENTS).roundToInt()
        if (now == lit) return
        lit = now
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val step = width.toFloat() / SEGMENTS
        val gap = step * 0.3f
        for (i in 0 until SEGMENTS) {
            paint.color = when {
                i >= lit -> 0x40FFFFFF
                i >= SEGMENTS - 1 -> Palette.RED
                i >= SEGMENTS - 3 -> Palette.WARNING
                else -> Palette.ACCENT
            }
            canvas.drawRoundRect(i * step, 0f, (i + 1) * step - gap, height.toFloat(), gap, gap, paint)
        }
    }

    private companion object {
        const val SEGMENTS = 10
    }
}

/**
 * A small CRT screen with the band on it. Dragging anywhere on it moves the band along with the finger;
 * the band wraps around from bottom to top as it does on the CRT.
 */
internal class BandView(context: Context, private val onMove: (Float) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val frame = RectF()
    private val clip = Path()
    private var position = 0f
    private val drag = VerticalDrag(this) { if (frame.height() > 0) onMove(it / frame.height()) }

    init {
        isFocusable = true
        contentDescription = context.getString(R.string.band_move)
        minimumHeight = dp(96)
        describe()
    }

    fun render(position: Float, enabled: Boolean) {
        enable(enabled)
        if (position == this.position) return
        this.position = position
        describe()
        invalidate()
    }

    private fun describe() {
        val text = context.getString(R.string.band_position, (position * 100).roundToInt())
        if (stateDescription?.toString() != text) stateDescription = text
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val edge = dp(1).toFloat()
        frame.set(edge, edge, w - edge, h - edge)
        clip.reset()
        clip.addRoundRect(frame, dp(12).toFloat(), dp(12).toFloat(), Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val count = canvas.save()
        canvas.clipPath(clip)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF24303A.toInt()
        canvas.drawRect(frame, paint)
        paint.color = 0x30000000
        val line = dp(4)
        var y = frame.top
        while (y < frame.bottom) {
            canvas.drawRect(frame.left, y, frame.right, y + line / 2f, paint)
            y += line
        }
        val center = frame.top + frame.height() * position
        drawBand(canvas, center)
        // The part that sticks out past one edge shows up at the other.
        drawBand(canvas, center - frame.height())
        drawBand(canvas, center + frame.height())
        canvas.restoreToCount(count)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1).toFloat()
        paint.color = 0x60FFFFFF
        canvas.drawRoundRect(frame, dp(12).toFloat(), dp(12).toFloat(), paint)
    }

    private fun drawBand(canvas: Canvas, center: Float) {
        val half = dp(9)
        if (center + half < frame.top || center - half > frame.bottom) return
        paint.style = Paint.Style.FILL
        paint.color = Palette.ACCENT
        canvas.drawRect(frame.left, center - half, frame.right, center + half, paint)
        paint.color = Palette.BACKGROUND
        val grip = dp(16)
        for (offset in -1..1) {
            val y = center + offset * dp(4)
            canvas.drawRect(frame.centerX() - grip, y - dp(1) / 2f, frame.centerX() + grip, y + dp(1) / 2f, paint)
        }
    }

    // There is no tap to pass on: this only drags. Screen readers use the scroll actions below.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = drag.handle(event)

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = SeekBar::class.java.name
        if (isEnabled) {
            info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
            info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (isEnabled) {
            when (action) {
                AccessibilityAction.ACTION_SCROLL_FORWARD.id -> { onMove(BAND_STEP); return true }
                AccessibilityAction.ACTION_SCROLL_BACKWARD.id -> { onMove(-BAND_STEP); return true }
            }
        }
        return super.performAccessibilityAction(action, arguments)
    }
}

/** How far one tap on an arrow moves the band. */
internal const val BAND_STEP = 0.01f
