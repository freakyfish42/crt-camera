package com.freakyfish.crtcamera.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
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
import kotlin.math.roundToInt

internal object Palette {
    val BACKGROUND = Color.rgb(0x10, 0x12, 0x14)
    val PANEL = Color.argb(0xEB, 0x15, 0x18, 0x1B)
    val SCRIM = Color.argb(0x99, 0, 0, 0)
    val RAISED = Color.argb(0x24, 0xFF, 0xFF, 0xFF)
    val TEXT = Color.rgb(0xE9, 0xEC, 0xEE)
    val MUTED = Color.rgb(0xB4, 0xBB, 0xC1)
    val ACCENT = Color.rgb(0x5C, 0xE1, 0xA5)
    val WARNING = Color.rgb(0xFF, 0xC4, 0x5C)
    val RED = Color.rgb(0xFF, 0x4D, 0x4D)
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

private fun Context.pressable(content: Drawable, radius: Float): Drawable =
    RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), content, rounded(Color.WHITE, radius))

internal fun TextView.style(sp: Float, color: Int = Palette.TEXT, bold: Boolean = false) {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    setTextColor(color)
    // Digits of equal width, so changing numbers don't jump about.
    fontFeatureSettings = "tnum"
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

internal fun Context.label(text: CharSequence = "", sp: Float = 13f, color: Int = Palette.MUTED): TextView =
    TextView(this).apply { style(sp, color); this.text = text }

/** A pill, drawn 36dp high inside a 48dp touch area. */
internal fun Context.pill(text: CharSequence): Button = Button(this, null, 0, 0).apply {
    stylePill(this)
    this.text = text
}

private fun stylePill(view: TextView) = with(view) {
    val radius = context.dp(18).toFloat()
    val fill = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), rounded(Palette.ACCENT, radius))
        addState(intArrayOf(), rounded(Palette.RAISED, radius))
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
    setPadding(dp(14), dp(8), dp(14), dp(8))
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

/** The scrolling page behind one tab. */
internal abstract class Page(context: Context) : ScrollView(context) {
    protected val content = context.column().apply { setPadding(dp(16), dp(8), dp(16), dp(16)) }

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
    private val gap = dp(8)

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

/** One choice out of a few. [name] is read out before each choice. */
internal class Choices<T>(
    private val name: String,
    private val text: (T) -> String,
    private val onPick: (Int, T) -> Unit,
    val view: ViewGroup,
) {
    private var items: List<T>? = null

    fun render(items: List<T>, selected: Int, enabled: (T) -> Boolean) {
        if (items != this.items) {
            this.items = items.toList()
            view.removeAllViews()
            items.forEachIndexed { index, item ->
                val chip = Chip(view.context)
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
        info.isChecked = isSelected
    }
}

/** A tab title; the open one has an accent line under it. */
internal class PanelTab(context: Context) : TextView(context) {
    private val line = android.graphics.Paint().apply { color = Palette.ACCENT }

    init {
        style(15f, bold = true)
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
        if (isSelected) canvas.drawRect(dp(16).toFloat(), height - dp(3).toFloat(), width - dp(16).toFloat(), height.toFloat(), line)
    }
}

internal class ToggleRow(context: Context, text: String, private val onToggle: (Boolean) -> Unit) : Switch(context) {
    private var value = false
    private var rendering = false
    private val settle = Runnable { apply(value) }

    init {
        this.text = text
        style(15f)
        minHeight = dp(48)
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setOnCheckedChangeListener { _, checked ->
            if (!rendering) {
                removeCallbacks(settle)
                postDelayed(settle, SETTLE_MS)
                onToggle(checked)
            }
        }
    }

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

/** A name, a value and a slider that ignores the camera's value while a finger is on it. */
internal class SliderRow(
    context: Context,
    name: String,
    private val format: (Float) -> String,
    private val onChange: (Float) -> Unit,
) : LinearLayout(context) {
    private val value = context.label(color = Palette.TEXT, sp = 14f)
    private val bar = SeekBar(context)
    private var fraction = 0f
    private var held = false
    private val settle = Runnable { held = false; apply(fraction) }

    init {
        orientation = VERTICAL
        val title = context.row()
        title.addView(context.label(name, 14f, Palette.TEXT), params(0, WRAP, 1f))
        title.addView(value)
        addView(title, params(MATCH, WRAP, top = dp(4)))
        bar.max = STEPS
        bar.minimumHeight = dp(48)
        bar.contentDescription = name
        bar.setPadding(dp(12), 0, dp(12), 0)
        // The slider's touch area reaches under its name, which takes no touches.
        addView(bar, params(MATCH, dp(48), top = -dp(8)))
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val now = progress.toFloat() / STEPS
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
        showValue(0f)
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
