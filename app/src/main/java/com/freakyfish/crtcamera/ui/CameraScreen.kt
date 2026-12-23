package com.freakyfish.crtcamera.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Insets
import android.os.Build
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.freakyfish.crtcamera.CaptureMode
import com.freakyfish.crtcamera.R

/**
 * The whole interface. The window stays portrait; when the phone is held sideways, the panel, status
 * lines, messages and lists are laid out for that hold and turned as a whole, and the buttons along
 * the shutter turn in place.
 */
// Views are built in code only, never from a layout file.
@SuppressLint("ViewConstructor")
class CameraScreen(context: Context, private val actions: UiActions) : FrameLayout(context) {
    /** The camera draws here. Always 9:16, upright as the phone's portrait side. */
    val preview = TextureView(context)

    private var state: UiState? = null
    private var insets = Edges()
    private var openTab: Int? = 0
    private var lastTab = 0

    /** What the phone's hold is, and what the turned parts are laid out for; they differ while fading. */
    private var rotation = 0
    private var laidOutRotation = 0
    private var turnAnimator: ValueAnimator? = null

    private val sizes = Sizes(bar = dp(100), zoom = dp(56), panelUpright = dp(340), panelSideways = dp(320))

    private val status = StatusLines(context)
    private val panel = context.column()
    private val tabs = ArrayList<TextView>()
    private val pages: List<Page>
    private val messageArea = FrameLayout(context)
    private val message = TextView(context)
    private val blocker = context.column()
    private val blockerText = context.label(sp = 17f, color = Palette.TEXT)
    private val blockerButton = context.bigButton("")
    private val refreshList = RefreshList(context, ::pickPreset, ::closeRefreshList)

    private val bar = context.row()
    private val shutter = ShutterButton(context)
    private val video = context.iconButton(R.drawable.ic_video, context.getString(R.string.mode_video))
    private val photo = context.iconButton(R.drawable.ic_photo, context.getString(R.string.mode_photo))
    private val panelButton = context.iconButton(R.drawable.ic_tune, context.getString(R.string.controls_show))
    private val zoomRow = context.row()
    private val zooms = zoomChoices(context, actions, zoomRow)

    private val turned = listOf(status, panel, messageArea, blocker, refreshList)
    private val hideMessage = Runnable { message.animate().alpha(0f).setDuration(FADE_MS) }
    private var backCallback: Any? = null

    init {
        setBackgroundColor(android.graphics.Color.BLACK)
        pages = listOf(CrtPage(context, actions, ::openRefreshList), CameraPage(context, actions), LookPage(context, actions))
        addView(preview)
        addView(status)
        buildMessage()
        buildPanel()
        buildBlocker()
        buildBar()
        zoomRow.gravity = Gravity.CENTER
        zoomRow.spaceOut()
        addView(zoomRow)
        refreshList.visibility = GONE
        addView(refreshList)
        openTab(0)
        render(UiState())
    }

    // region Building

    private fun buildMessage() {
        message.style(15f)
        message.gravity = Gravity.CENTER
        message.background = rounded(0xF0262B30.toInt(), dp(12).toFloat())
        message.setPadding(dp(16), dp(10), dp(16), dp(10))
        message.alpha = 0f
        message.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        messageArea.addView(
            message,
            LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(16), dp(16), dp(16), dp(16)) },
        )
        addView(messageArea)
    }

    private fun buildPanel() {
        panel.setBackgroundColor(Palette.PANEL)
        panel.isClickable = true
        val row = context.row()
        listOf(R.string.tab_crt, R.string.tab_camera, R.string.tab_look).forEachIndexed { index, title ->
            val tab = PanelTab(context)
            tab.text = context.getString(title)
            tab.setOnClickListener { openTab(index) }
            tabs += tab
            row.addView(tab, params(0, MATCH, 1f))
        }
        panel.addView(row, params(MATCH, dp(48)))
        val body = FrameLayout(context)
        pages.forEach { body.addView(it, LayoutParams(MATCH, MATCH)) }
        panel.addView(body, params(MATCH, 0, 1f))
        addView(panel)
    }

    private fun buildBlocker() {
        blocker.setBackgroundColor(Palette.BACKGROUND)
        blocker.gravity = Gravity.CENTER
        blocker.isClickable = true
        blockerText.gravity = Gravity.CENTER
        blocker.addView(blockerText, params(WRAP, WRAP))
        blockerButton.setOnClickListener { actions.blockerButton() }
        blocker.addView(blockerButton, params(WRAP, WRAP, top = dp(20)))
        blocker.visibility = GONE
        addView(blocker)
    }

    private fun buildBar() {
        bar.setBackgroundColor(Palette.SCRIM)
        bar.isClickable = true
        video.setOnClickListener { if (!video.isSelected) actions.setMode(CaptureMode.VIDEO) }
        photo.setOnClickListener { if (!photo.isSelected) actions.setMode(CaptureMode.PHOTO) }
        shutter.setOnClickListener { actions.shutter() }
        panelButton.setOnClickListener { openTab(if (openTab == null) lastTab else null) }

        val modes = context.row().apply { gravity = Gravity.CENTER }
        modes.addView(video, params(dp(52), dp(56)))
        modes.addView(photo, params(dp(52), dp(56)))
        val end = context.row().apply { gravity = Gravity.CENTER }
        end.addView(panelButton, params(dp(56), dp(56)))
        bar.addView(modes, params(0, MATCH, 1f))
        bar.addView(shutter, params(dp(76), dp(76)))
        bar.addView(end, params(0, MATCH, 1f))
        addView(bar)
    }

    // endregion

    /** Shows [state]. Cheap to call often: views are only touched where something changed. */
    fun render(state: UiState) {
        val before = this.state
        if (before == state) return
        this.state = state
        if (onlySoundLevelChanged(before, state)) {
            state.soundLevel?.let(status.meter::render)
            return
        }
        val enabled = enabledFor(state)
        status.render(state)
        pages.forEach { it.render(state, enabled) }

        shutter.render(state.mode, state.recording, enabled.shutter)
        video.isSelected = state.mode == CaptureMode.VIDEO
        photo.isSelected = state.mode == CaptureMode.PHOTO
        video.enable(enabled.setup)
        photo.enable(enabled.setup)
        zooms.render(state.zooms, selectedZoom(state)) { enabled.setup }
        turnIcons(animate = false)

        state.blocker?.let {
            blockerText.show(it.message)
            blockerButton.show(it.button.orEmpty())
            blockerButton.shown(it.button != null)
        }
        if (!enabled.refresh || state.blocker != null) closeRefreshList()
        showParts()
    }

    /** Opens the CRT (0), Camera (1) or Look (2) tab, or closes the panel when [index] is null. */
    fun openTab(index: Int?) {
        val tab = index?.coerceIn(pages.indices)
        openTab = tab
        if (tab != null) {
            lastTab = tab
            tabs.forEachIndexed { i, view -> view.isSelected = i == tab }
            pages.forEachIndexed { i, page -> page.shown(i == tab) }
        }
        panelButton.setImageResource(if (tab == null) R.drawable.ic_tune else R.drawable.ic_close)
        panelButton.contentDescription =
            context.getString(if (tab == null) R.string.controls_show else R.string.controls_hide)
        showParts()
    }

    fun showMessage(text: String) {
        message.text = text
        message.animate().cancel()
        message.animate().alpha(1f).setDuration(FADE_MS)
        removeCallbacks(hideMessage)
        postDelayed(hideMessage, 2000L + 40L * text.length.coerceAtMost(100))
    }

    /**
     * Tells how the phone is held, in degrees clockwise from upright as OrientationEventListener gives
     * them: at 90 the phone's left edge is up. In-between angles go to the nearest quarter.
     */
    fun setDeviceRotation(degrees: Int) {
        val target = quarterTurn(degrees)
        if (target == rotation) return
        rotation = target
        turnIcons(animate = isLaidOut)
        turnAnimator?.cancel()
        if (!isLaidOut) {
            applyRotation()
            return
        }
        // Turning a whole panel looks messy, so it fades out, changes shape and fades in again.
        val start = panel.alpha
        turnAnimator = ValueAnimator.ofFloat(start, 0f).apply {
            duration = FADE_MS
            addUpdateListener { fadeTurned(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    applyRotation()
                    turnAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                        duration = FADE_MS
                        addUpdateListener { fadeTurned(it.animatedValue as Float) }
                        start()
                    }
                }
            })
            start()
        }
    }

    /** Closes the list of presets if it is open. For the back button before Android 13; later it works by itself. */
    fun back(): Boolean {
        if (refreshList.visibility != VISIBLE) return false
        closeRefreshList()
        return true
    }

    fun openRefreshList() {
        val state = state ?: return
        if (!enabledFor(state).refresh || state.blocker != null) return
        refreshList.open(state.refreshHz)
        refreshList.shown(true)
        catchBack(true)
    }

    private fun closeRefreshList() {
        refreshList.shown(false)
        catchBack(false)
    }

    private fun pickPreset(preset: com.freakyfish.crtcamera.RefreshPreset) {
        closeRefreshList()
        actions.setRefresh(preset.hz)
    }

    private fun catchBack(on: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || on == (backCallback != null)) return
        val dispatcher = findOnBackInvokedDispatcher() ?: return
        if (on) {
            val callback = OnBackInvokedCallback { closeRefreshList() }
            dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        } else {
            dispatcher.unregisterOnBackInvokedCallback(backCallback as OnBackInvokedCallback)
            backCallback = null
        }
    }

    private fun showParts() {
        val state = state ?: return
        val blocked = state.blocker != null
        blocker.shown(blocked)
        status.shown(!blocked)
        panel.shown(!blocked && openTab != null)
        panelButton.enable(!blocked)
        zoomRow.shown(zoomShown(state))
        // The free part of the picture depends on what is open.
        requestLayout()
    }

    /** With the panel open the picture needs the room more; the Camera tab has the zoom steps too. */
    private fun zoomShown(state: UiState) = state.blocker == null && openTab == null && state.zooms.size > 1

    // region Rotation and layout

    private fun turnIcons(animate: Boolean) {
        val icons = listOf(video, photo, panelButton, shutter) + (0 until zoomRow.childCount).map(zoomRow::getChildAt)
        for (icon in icons) {
            // Without animate this is also the path for a normal render, which must not cut a turn short.
            if (animate) {
                icon.animate().rotation(nearestAngle(icon.rotation, -rotation.toFloat())).setDuration(TURN_MS)
            } else if (!isLaidOut || !icon.isLaidOut) {
                icon.rotation = -rotation.toFloat()
            }
        }
    }

    private fun fadeTurned(alpha: Float) = turned.forEach { it.alpha = alpha }

    private fun applyRotation() {
        laidOutRotation = rotation
        turned.forEach { it.rotation = -rotation.toFloat() }
        requestLayout()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val edges: Insets = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        this.insets = Edges(edges.left, edges.top, edges.right, edges.bottom)
        requestLayout()
        return WindowInsets.CONSUMED
    }

    private fun boxes(width: Int, height: Int): ScreenBoxes = layoutScreen(
        width, height, insets, sizes, laidOutRotation,
        panelOpen = panel.visibility == VISIBLE,
        zoomShown = zoomRow.visibility == VISIBLE,
    )

    private fun pad(view: View, edges: Edges) {
        if (view.paddingLeft != edges.left || view.paddingTop != edges.top ||
            view.paddingRight != edges.right || view.paddingBottom != edges.bottom
        ) {
            view.setPadding(edges.left, edges.top, edges.right, edges.bottom)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val boxes = boxes(width, height)
        val sideways = isSideways(laidOutRotation)

        pad(bar, Edges(insets.left, 0, insets.right, insets.bottom))
        pad(refreshList, edgesAsHeld(insets, laidOutRotation))
        val margin = dp(32)
        val blockerInsets = edgesAsHeld(insets.copy(bottom = 0), laidOutRotation)
        pad(blocker, Edges(blockerInsets.left + margin, blockerInsets.top, blockerInsets.right + margin, blockerInsets.bottom))

        measure(preview, boxes.preview, false)
        measure(bar, boxes.bar, false)
        measure(zoomRow, boxes.zoom, false)
        measure(panel, boxes.panel, sideways)
        measure(refreshList, Box(0, 0, width, height), sideways)
        measure(blocker, Box(0, 0, width, boxes.bar.top), sideways)
        val statusLength = if (sideways) boxes.free.height else boxes.free.width
        status.measure(exactly(statusLength), MeasureSpec.makeMeasureSpec(width / 2, MeasureSpec.AT_MOST))
        measure(messageArea, messageBox(boxes.free, statusThickness(), laidOutRotation), sideways)
    }

    private fun statusThickness() = if (status.visibility == VISIBLE) status.measuredHeight else 0

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.EXACTLY)

    private fun measure(view: View, box: Box, sideways: Boolean) {
        if (view.visibility == GONE) return
        view.measure(exactly(if (sideways) box.height else box.width), exactly(if (sideways) box.width else box.height))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top
        val boxes = boxes(width, height)
        place(preview, boxes.preview)
        place(bar, boxes.bar)
        place(zoomRow, boxes.zoom)
        place(panel, boxes.panel)
        place(refreshList, Box(0, 0, width, height))
        place(blocker, Box(0, 0, width, boxes.bar.top))
        place(status, statusBox(boxes.free, statusThickness(), laidOutRotation))
        place(messageArea, messageBox(boxes.free, statusThickness(), laidOutRotation))
    }

    /** Centers [view] on [box]. Its own rotation, around its center, then makes it fill the box. */
    private fun place(view: View, box: Box) {
        if (view.visibility == GONE) return
        val x = box.left + (box.width - view.measuredWidth) / 2
        val y = box.top + (box.height - view.measuredHeight) / 2
        view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
    }

    // endregion

    override fun generateDefaultLayoutParams(): LayoutParams = LayoutParams(MATCH, MATCH)

    override fun onDetachedFromWindow() {
        turnAnimator?.end()
        removeCallbacks(hideMessage)
        message.alpha = 0f
        catchBack(false)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val FADE_MS = 130L
        const val TURN_MS = 220L
    }
}
