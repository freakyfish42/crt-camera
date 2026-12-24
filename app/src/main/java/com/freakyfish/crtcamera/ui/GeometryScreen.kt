package com.freakyfish.crtcamera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.geometry.Advice
import com.freakyfish.crtcamera.geometry.CrtModel
import com.freakyfish.crtcamera.geometry.Fault
import com.freakyfish.crtcamera.geometry.GeometryReading
import com.freakyfish.crtcamera.geometry.GeometryResult
import kotlin.math.min

/** What the geometry check found and what to change next, over the whole screen. */
// Views are built in code only, never from a layout file.
@SuppressLint("ViewConstructor")
internal class GeometryScreen(context: Context, private val actions: UiActions) : LinearLayout(context) {
    private val words = GeometryText(context)
    private val models = Choices<CrtModel>(
        context.getString(R.string.crt), { context.getString(it.label) }, { _, model -> actions.setCrtModel(model) }, context.row(),
    )
    private val picture = GridPicture(context)
    private val waiting = context.label(sp = 15f)
    private val headline = context.label(sp = 20f, color = Palette.TEXT)
    private val details = context.label(sp = 15f, color = Palette.TEXT)
    private val findings = context.column()
    private val amounts = HashMap<Fault, TextView>()
    private val cells = context.label()
    private val access = context.label()
    private val everything = context.label()
    private val skip = context.pill(context.getString(R.string.geometry_skip))
    private val scroller = ScrollView(context)
    private val again = context.bigButton(context.getString(R.string.geometry_again))
    private val aim = context.pill(context.getString(R.string.geometry_aim))
    private val pictureArea = FrameLayout(context)
    private val side = context.column()
    private var shown: GeometryState? = null

    init {
        setBackgroundColor(Palette.BACKGROUND)
        isClickable = true
        accessibilityPaneTitle = context.getString(R.string.geometry)
        waiting.gravity = Gravity.CENTER
        waiting.setPadding(dp(24), dp(24), dp(24), dp(24))
        pictureArea.addView(picture, FrameLayout.LayoutParams(MATCH, MATCH))
        pictureArea.addView(waiting, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(pictureArea)

        val head = context.row()
        val back = context.iconButton(R.drawable.ic_back, context.getString(R.string.back))
        back.setOnClickListener { actions.closeGeometry() }
        head.addView(back, params(dp(48), dp(48)))
        head.addView(sideScroller(models.view as LinearLayout), params(0, WRAP, 1f))
        side.addView(head, params(MATCH, WRAP))

        val texts = context.column().apply { setPadding(dp(PAGE_EDGE), dp(4), dp(PAGE_EDGE), dp(16)) }
        headline.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        texts.addView(headline, params(MATCH, WRAP))
        texts.addView(details, params(MATCH, WRAP, top = dp(4)))
        for (fault in Fault.entries) findings.addView(finding(fault), params(MATCH, WRAP))
        skip.setOnClickListener { actions.skipGeometryStep() }
        texts.addView(skip, params(WRAP, WRAP, top = dp(4)))
        texts.addView(findings, params(MATCH, WRAP, top = dp(16)))
        texts.addView(cells, params(MATCH, WRAP, top = dp(8)))
        texts.addView(access, params(MATCH, WRAP, top = dp(16)))
        texts.addView(everything, params(MATCH, WRAP, top = dp(16)))
        scroller.isVerticalScrollBarEnabled = false
        scroller.isVerticalFadingEdgeEnabled = true
        scroller.setFadingEdgeLength(dp(24))
        scroller.addView(texts, FrameLayout.LayoutParams(MATCH, WRAP))
        side.addView(scroller, params(MATCH, 0, 1f))

        val buttons = context.row().apply { setPadding(dp(PAGE_EDGE), dp(8), dp(PAGE_EDGE), dp(12)) }
        aim.setOnClickListener { actions.closeGeometry() }
        again.setOnClickListener { actions.checkGeometry() }
        buttons.addView(aim, params(WRAP, WRAP).apply { marginEnd = dp(12) })
        buttons.addView(again, params(0, WRAP, 1f))
        side.addView(buttons, params(MATCH, WRAP))
        addView(side)
        arrange(sideways = true)
    }

    private fun finding(fault: Fault): View = context.row().apply {
        val amount = context.label()
        amounts[fault] = amount
        addView(context.label(words.name(fault)), params(0, WRAP, 1f).apply { marginEnd = dp(12) })
        addView(amount)
        setPadding(0, dp(3), 0, dp(3))
    }

    fun render(state: GeometryState) {
        if (state == shown) return
        val advised = shown?.advice !== state.advice
        shown = state
        models.render(CrtModel.entries, state.model.ordinal) { !state.checking }
        again.enable(!state.checking)
        val reading = state.reading
        picture.show(reading)
        waiting.shown(reading == null)
        waiting.show(if (state.checking) context.getString(R.string.geometry_checking) else "")
        val result = reading?.result
        val advice = state.advice
        when {
            state.checking && reading == null -> {
                headline.show("")
                details.show("")
            }
            result == null || advice == null -> {
                headline.show(context.getString(R.string.geometry_none))
                details.show(context.getString(R.string.geometry_none_help))
            }
            else -> {
                headline.show(words.headline(advice, state.model))
                details.show(words.details(advice, state.model, result))
            }
        }
        again.show(context.getString(if (state.checking) R.string.geometry_checking else R.string.geometry_again))
        headline.setTextColor(if (result != null && advice != null && advice !is Advice.Adjust) Palette.ACCENT else Palette.TEXT)
        findings.shown(result != null)
        result?.let { showFindings(it, state) }
        val hint = result?.let { words.cells(it, state.model) }
        cells.shown(hint != null)
        cells.show(hint.orEmpty())
        skip.shown(result != null && advice is Advice.Adjust)
        skip.enable(!state.checking)
        everything.shown(state.model.everything != null)
        everything.show(state.model.everything?.let(context::getString).orEmpty())
        access.shown(result != null && advice is Advice.Adjust)
        access.show(context.getString(R.string.access, context.getString(state.model.access)))
        if (advised) scroller.scrollTo(0, 0)
    }

    private fun showFindings(result: GeometryResult, state: GeometryState) {
        val now = (state.advice as? Advice.Adjust)?.fault
        for ((fault, view) in amounts) {
            val amount = words.amount(fault, result.amounts.getValue(fault))
            val good = result.weight(fault) <= 1
            view.show(
                when {
                    good -> context.getString(R.string.finding_good, amount)
                    fault in state.model.inside -> context.getString(R.string.finding_inside, amount)
                    !state.model.canAdjust(fault) -> context.getString(R.string.finding_fixed, amount)
                    else -> amount
                },
            )
            view.setTextColor(if (good) Palette.ACCENT else if (fault == now) Palette.WARNING else Palette.MUTED)
        }
    }

    /** The picture goes beside the text when there is more width than height. */
    private fun arrange(sideways: Boolean) {
        orientation = if (sideways) HORIZONTAL else VERTICAL
        pictureArea.layoutParams = if (sideways) params(0, MATCH, 1.1f) else params(MATCH, 0, 0.7f)
        side.layoutParams = if (sideways) params(0, MATCH, 1f) else params(MATCH, 0, 1f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sideways = MeasureSpec.getSize(widthMeasureSpec) > MeasureSpec.getSize(heightMeasureSpec)
        if (sideways != (orientation == HORIZONTAL)) arrange(sideways)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** The test grid as it is, with the lines as they should be over it. */
private class GridPicture(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private val path = Path()
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.ACCENT
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat()
    }
    private val place = RectF()

    init {
        contentDescription = context.getString(R.string.geometry_picture)
    }

    fun show(reading: GeometryReading?) {
        if (reading?.picture === bitmap) return
        bitmap = reading?.picture
        path.rewind()
        val spots = reading?.wanted.orEmpty()
        for (lines in listOf(spots.groupBy { it.column }.values.map { it.sortedBy { s -> s.row } }, spots.groupBy { it.row }.values.map { it.sortedBy { s -> s.column } })) {
            for (points in lines) points.forEachIndexed { i, spot -> if (i == 0) path.moveTo(spot.x, spot.y) else path.lineTo(spot.x, spot.y) }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = bitmap ?: return
        val edge = dp(12)
        val scale = min((width - 2f * edge) / bitmap.width, (height - 2f * edge) / bitmap.height)
        if (scale <= 0) return
        canvas.translate((width - bitmap.width * scale) / 2, (height - bitmap.height * scale) / 2)
        canvas.scale(scale, scale)
        place.set(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        canvas.drawBitmap(bitmap, null, place, smooth)
        line.strokeWidth = dp(1) / scale
        canvas.drawPath(path, line)
    }
}
