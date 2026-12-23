package com.freakyfish.crtcamera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.freakyfish.crtcamera.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object Palette {
    val BACKGROUND = Color.rgb(0x10, 0x12, 0x14)
    val PANEL = Color.rgb(0x15, 0x18, 0x1B)
    /** Behind anything that lies on the picture; dark enough for text over a white screen. */
    val SCRIM = Color.argb(0xB3, 0x0A, 0x0C, 0x0E)
    val RAISED = Color.argb(0x24, 0xFF, 0xFF, 0xFF)
    val TEXT = Color.rgb(0xE9, 0xEC, 0xEE)
    val MUTED = Color.rgb(0xB4, 0xBB, 0xC1)
    val ACCENT = Color.rgb(0x5C, 0xE1, 0xA5)
    val WARNING = Color.rgb(0xFF, 0xC4, 0x5C)
    val RED = Color.rgb(0xFF, 0x4D, 0x4D)
    /** Dark enough for white text. */
    val RED_FILL = Color.rgb(0xC6, 0x28, 0x28)
}

internal const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
internal const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
internal const val DISABLED_ALPHA = 0.38f

/** How long a control keeps what the person chose before it falls back to what the camera says. */
private const val SETTLE_MS = 300L

internal fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()
internal fun Context.dp(value: Int): Int = dp(value.toFloat())
internal fun View.dp(value: Int): Int = context.dp(value)

internal fun TextView.show(value: CharSequence) {
    if (text.toString() != value.toString()) text = value
}

internal fun View.enable(on: Boolean) {
    if (isEnabled != on) {
        isEnabled = on
        alpha = if (on) 1f else DISABLED_ALPHA
    }
}

internal fun View.shown(on: Boolean) {
    val value = if (on) View.VISIBLE else View.GONE
    if (visibility != value) visibility = value
}

internal fun rounded(color: Int, radius: Float): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = radius }

internal fun Context.pressable(content: Drawable, radius: Float): Drawable =
    RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), content, rounded(Color.WHITE, radius))

internal fun TextView.style(sp: Float, color: Int = Palette.TEXT, bold: Boolean = false) {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    setTextColor(color)
    // Digits of equal width, so changing numbers don't jump about.
    fontFeatureSettings = "tnum"
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

internal fun Context.label(text: CharSequence = "", sp: Float = 14f, color: Int = Palette.MUTED): TextView =
    TextView(this).apply { style(sp, color); this.text = text }

/** A pill, drawn 36dp high inside a 48dp touch area. */
internal fun Context.pill(text: CharSequence): Button = Button(this, null, 0, 0).apply {
    stylePill(this)
    this.text = text
}

private fun stylePill(view: TextView, color: Int = Palette.RAISED) = with(view) {
    val radius = context.dp(18).toFloat()
    val fill = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), rounded(Palette.ACCENT, radius))
        addState(intArrayOf(), rounded(color, radius))
    }
    background = InsetDrawable(context.pressable(fill, radius), 0, dp(6), 0, dp(6))
    style(14f)
    setTextColor(
        ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(Palette.BACKGROUND, Palette.TEXT),
        ),
    )
    gravity = Gravity.CENTER
    minHeight = dp(48)
    minWidth = dp(48)
    setPadding(dp(12), dp(8), dp(12), dp(8))
    isFocusable = true
}

internal fun Context.bigButton(text: CharSequence): Button = Button(this, null, 0, 0).apply {
    val radius = dp(12).toFloat()
    background = pressable(rounded(Palette.ACCENT, radius), radius)
    style(16f, Palette.BACKGROUND, bold = true)
    gravity = Gravity.CENTER
    minHeight = dp(52)
    setPadding(dp(16), dp(8), dp(16), dp(8))
    isFocusable = true
    this.text = text
}

internal fun Context.iconButton(icon: Int, description: CharSequence): ImageButton =
    ImageButton(this, null, 0, 0).apply {
        setImageResource(icon)
        imageTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(Palette.ACCENT, Palette.TEXT),
        )
        background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, null)
        scaleType = android.widget.ImageView.ScaleType.CENTER
        contentDescription = description
        isFocusable = true
    }

internal fun Context.column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

internal fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

/** Puts 8dp between the children. */
internal fun LinearLayout.spaceOut() {
    showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    dividerDrawable = GradientDrawable().apply { setSize(dp(8), 0) }
}

internal fun params(width: Int, height: Int, weight: Float = 0f, top: Int = 0) =
    LinearLayout.LayoutParams(width, height, weight).apply { topMargin = top }

internal const val PAGE_EDGE = 14

/** The scrolling page behind one tab. */
internal abstract class Page(context: Context) : ScrollView(context) {
    protected val content = context.column().apply { setPadding(dp(PAGE_EDGE), dp(8), dp(PAGE_EDGE), dp(16)) }

    init {
        // A fade instead of a scroll bar tells that there is more below.
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(24))
        addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
    }

    protected fun text(id: Int): String = context.getString(id)

    protected fun <T : View> add(view: T, top: Int = 0): T {
        content.addView(view, params(MATCH, WRAP, top = dp(top)))
        return view
    }

    abstract fun render(state: UiState, enabled: Enabled)
}

/** One line of buttons that scrolls when it doesn't fit. */
internal fun sideScroller(line: LinearLayout): HorizontalScrollView {
    val context = line.context
    line.spaceOut()
    return HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(context.dp(24))
        addView(line)
    }
}

/** Lines children up and wraps them, so chips stay readable with large fonts. */
internal class FlowLayout(context: Context) : ViewGroup(context) {
    private val gap = dp(6)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val bounded = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
        val limit = if (bounded) MeasureSpec.getSize(widthMeasureSpec) else Int.MAX_VALUE
        val spec = if (bounded) MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST) else widthMeasureSpec
        for (i in 0 until childCount) getChildAt(i).measure(spec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val (width, height) = arrange(limit, place = false)
        setMeasuredDimension(
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) limit else width,
            resolveSize(height, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        arrange(r - l, place = true)
    }

    private fun arrange(limit: Int, place: Boolean): Pair<Int, Int> {
        var x = 0
        var y = 0
        var line = 0
        var widest = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            if (x > 0 && x + child.measuredWidth > limit) {
                x = 0
                y += line
                line = 0
            }
            if (place) child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
            x += child.measuredWidth
            widest = max(widest, x)
            x += gap
            line = max(line, child.measuredHeight)
        }
        return widest to y + line
    }
}

/** One choice out of a few. [name] is read out before each choice. [onPicture] is for choices without a panel behind them. */
internal class Choices<T>(
    private val name: String,
    private val text: (T) -> String,
    private val onPick: (Int, T) -> Unit,
    val view: ViewGroup,
    private val onPicture: Boolean = false,
) {
    private var items: List<T>? = null

    fun render(items: List<T>, selected: Int, enabled: (T) -> Boolean) {
        if (items != this.items) {
            this.items = items.toList()
            view.removeAllViews()
            items.forEachIndexed { index, item ->
                val chip = Chip(view.context)
                if (onPicture) stylePill(chip, Palette.SCRIM)
                chip.text = text(item)
                chip.contentDescription = view.context.getString(R.string.choice, name, text(item))
                chip.setOnClickListener { if (!chip.isSelected) onPick(index, item) }
                view.addView(chip, ViewGroup.LayoutParams(WRAP, WRAP))
            }
        }
        items.forEachIndexed { index, item ->
            val chip = view.getChildAt(index)
            if (chip.isSelected != (index == selected)) chip.isSelected = index == selected
            chip.enable(enabled(item))
        }
    }
}

internal class Chip(context: Context) : TextView(context) {
    init {
        stylePill(this)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = RadioButton::class.java.name
        info.isCheckable = true
        @Suppress("DEPRECATION")
        info.isChecked = isSelected
    }
}

/** A tab title; the open one has an accent line under it. */
internal class PanelTab(context: Context) : TextView(context) {
    private val line = Paint().apply { color = Palette.ACCENT }

    init {
        style(14f, bold = true)
        setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, TypedValue.COMPLEX_UNIT_SP)
        setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                intArrayOf(Palette.TEXT, Palette.MUTED),
            ),
        )
        gravity = Gravity.CENTER
        maxLines = 1
        isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, ColorDrawable(Color.WHITE))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (isSelected) canvas.drawRect(dp(12).toFloat(), height - dp(3).toFloat(), width - dp(12).toFloat(), height.toFloat(), line)
    }
}

/** A setting's name with its choices beside it, or below it where they don't fit. */
internal class LabeledRow(context: Context, name: CharSequence, private val choices: View) : ViewGroup(context) {
    private val label = context.label(name, color = Palette.TEXT)
    private val gap = dp(12)
    private var beside = true

    init {
        addView(label)
        addView(choices)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val spec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        label.measure(spec, free)
        choices.measure(free, free)
        beside = label.measuredWidth + gap + choices.measuredWidth <= width
        if (!beside) choices.measure(spec, free)
        val height = if (beside) max(label.measuredHeight, choices.measuredHeight) else dp(8) + label.measuredHeight + choices.measuredHeight
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val height = b - t
        val labelTop = if (beside) (height - label.measuredHeight) / 2 else dp(8)
        label.layout(0, labelTop, label.measuredWidth, labelTop + label.measuredHeight)
        val left = if (beside) r - l - choices.measuredWidth else 0
        choices.layout(left, height - choices.measuredHeight, left + choices.measuredWidth, height)
    }
}

internal class ToggleRow(context: Context, text: String, private val onToggle: (Boolean) -> Unit) : Switch(context) {
    private var value = false
    private var rendering = false
    private val settle = Runnable { apply(value) }

    init {
        this.text = text
        style(14f)
        minHeight = dp(48)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        val knob = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(dp(20), dp(20))
            color = checkedColors(Palette.BACKGROUND, Palette.TEXT)
        }
        // An InsetDrawable would not do: the switch takes its insets as room to grow into.
        thumbDrawable = LayerDrawable(arrayOf(knob)).apply { setLayerInset(0, dp(4), dp(4), dp(4), dp(4)) }
        trackDrawable = GradientDrawable().apply {
            setSize(dp(50), dp(28))
            cornerRadius = dp(14).toFloat()
            color = checkedColors(Palette.ACCENT, 0x4DFFFFFF)
        }
        switchMinWidth = dp(50)
        setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                removeCallbacks(settle)
                postDelayed(settle, SETTLE_MS)
                onToggle(checked)
            }
        }
    }

    private fun checkedColors(on: Int, off: Int) =
        ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(on, off))

    fun render(on: Boolean, enabled: Boolean) {
        value = on
        apply(on)
        enable(enabled)
    }

    private fun apply(on: Boolean) {
        if (isChecked == on) return
        rendering = true
        isChecked = on
        rendering = false
    }
}

/** A slider's line, filled from [origin] to the thumb, with a mark at an origin that isn't an end. */
private class SliderTrack(context: Context, private val origin: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val half = context.dp(2).toFloat()
    private val mark = context.dp(6).toFloat()

    override fun draw(canvas: Canvas) {
        val left = bounds.left.toFloat()
        val y = bounds.exactCenterY()
        val zero = left + bounds.width() * origin
        val now = left + bounds.width() * level / 10_000f
        paint.color = 0x4DFFFFFF
        canvas.drawRoundRect(left, y - half, bounds.right.toFloat(), y + half, half, half, paint)
        if (origin > 0f && origin < 1f) canvas.drawRoundRect(zero - half / 2, y - mark, zero + half / 2, y + mark, half, half, paint)
        paint.color = Palette.ACCENT
        canvas.drawRoundRect(min(zero, now), y - half, max(zero, now), y + half, half, half, paint)
    }

    override fun onLevelChange(level: Int): Boolean {
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * A name, a value and a slider that ignores the camera's value while a finger is on it.
 * With [rest], the slider ticks at that place and a double tap on the name goes back to it.
 */
internal class SliderRow(
    context: Context,
    name: String,
    private var rest: Float? = null,
    private val format: (Float) -> String,
    private val onChange: (Float) -> Unit,
) : LinearLayout(context) {
    private val value = context.label(color = Palette.TEXT)
    private val bar = SeekBar(context)
    private var fraction = 0f
    private var held = false
    private var shown = 0f
    private val settle = Runnable { held = false; apply(fraction) }

    init {
        orientation = VERTICAL
        val title = context.row()
        title.addView(context.label(name, color = Palette.TEXT), params(0, WRAP, 1f))
        title.addView(value)
        title.minimumHeight = dp(28)
        addView(title, params(MATCH, WRAP))
        bar.max = STEPS
        bar.minimumHeight = dp(48)
        bar.contentDescription = name
        bar.setPadding(dp(10), 0, dp(10), 0)
        bar.progressDrawable = SliderTrack(context, rest ?: 0f)
        bar.thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(dp(20), dp(20))
            setColor(Palette.TEXT)
        }
        bar.splitTrack = false
        addView(bar, params(MATCH, dp(48), top = -dp(12)))
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val now = progress.toFloat() / STEPS
                if (atRest(now) && !atRest(shown)) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                showValue(now)
                onChange(now)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                removeCallbacks(settle)
                held = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                postDelayed(settle, SETTLE_MS)
            }
        })
        if (rest != null) resetOnDoubleTap(title)
        value.text = format(0f)
        bar.stateDescription = value.text
    }

    fun restAt(fraction: Float) {
        rest = fraction
        bar.progressDrawable = SliderTrack(context, fraction)
    }

    private fun atRest(fraction: Float) = rest?.let { format(fraction) == format(it) } ?: false

    private fun reset() {
        val rest = rest ?: return
        if (!bar.isEnabled) return
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        apply(rest)
        onChange(rest)
    }

    // Screen readers get the reset as an action of the slider instead.
    @SuppressLint("ClickableViewAccessibility")
    private fun resetOnDoubleTap(title: View) {
        val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                reset()
                return true
            }
        })
        title.setOnTouchListener { _, event -> taps.onTouchEvent(event) }
        bar.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (host.isEnabled) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_reset, context.getString(R.string.reset)))
                }
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action != R.id.action_reset) return super.performAccessibilityAction(host, action, args)
                reset()
                return true
            }
        }
    }

    fun render(fraction: Float, enabled: Boolean = true) {
        this.fraction = fraction
        if (!held) apply(fraction)
        if (bar.isEnabled != enabled) {
            bar.isEnabled = enabled
            alpha = if (enabled) 1f else DISABLED_ALPHA
        }
    }

    private fun apply(fraction: Float) {
        val progress = (fraction * STEPS).roundToInt()
        if (bar.progress != progress) bar.progress = progress
        showValue(fraction)
    }

    private fun showValue(fraction: Float) {
        shown = fraction
        val text = format(fraction)
        if (value.text.toString() == text) return
        value.text = text
        bar.stateDescription = text
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(settle)
        held = false
        super.onDetachedFromWindow()
    }

    private companion object {
        const val STEPS = 1000
    }
}

/** Makes [view] act once on a tap and keep going while it is held. */
internal fun repeatWhileHeld(view: View, action: (repeat: Boolean) -> Unit) {
    val again = object : Runnable {
        override fun run() {
            // isPressed goes false when the finger lifts, slides off or the panel starts to scroll.
            if (!view.isPressed || !view.isEnabled || !view.isAttachedToWindow) return
            action(true)
            view.postDelayed(this, REPEAT_MS)
        }
    }
    view.setOnClickListener { action(false) }
    view.setOnLongClickListener {
        action(false)
        view.removeCallbacks(again)
        view.postDelayed(again, REPEAT_MS)
        true
    }
}

private const val REPEAT_MS = 90L

/** Follows one finger and reports how far it moved up or down. */
internal class VerticalDrag(private val view: View, private val onMove: (Float) -> Unit) {
    private var pointer = MotionEvent.INVALID_POINTER_ID
    private var last = 0f

    fun handle(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!view.isEnabled) return false
                pointer = event.getPointerId(0)
                last = event.y
                view.parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointer)
                if (index < 0) return true
                val y = event.getY(index)
                if (y != last) onMove(y - last)
                last = y
            }
            MotionEvent.ACTION_POINTER_UP ->
                if (event.getPointerId(event.actionIndex) == pointer) pointer = MotionEvent.INVALID_POINTER_ID
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pointer = MotionEvent.INVALID_POINTER_ID
        }
        return true
    }
}
