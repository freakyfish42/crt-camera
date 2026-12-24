package com.freakyfish.crtcamera.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.freakyfish.crtcamera.LookPreset
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.RefreshPreset
import com.freakyfish.crtcamera.SavedSetup

/**
 * Full-screen list of saved setups and known refresh rates, with a search field and buttons to show
 * one group only.
 *
 * It asks its questions inside the list, not in dialogs, as those would stay upright when the phone is
 * held sideways. So does the keyboard, which is why everything here also works without typing.
 */
// Views are built in code only, never from a layout file.
@SuppressLint("ViewConstructor")
internal class RefreshList(
    context: Context,
    private val onPick: (RefreshPreset) -> Unit,
    onClose: () -> Unit,
    private val onUse: (SavedSetup) -> Unit = {},
    private val onSave: (String) -> Unit = {},
    private val onDelete: (SavedSetup) -> Unit = {},
) : LinearLayout(context) {
    private sealed interface Row {
        data class Heading(val text: String) : Row
        data class Save(val name: String) : Row
        data class Setup(val setup: SavedSetup) : Row
        data class Rate(val preset: RefreshPreset) : Row
        data object Empty : Row
    }

    private var rows: List<Row> = emptyList()
    private var current = 0.0
    private var setups: List<SavedSetup> = emptyList()
    /** The setup that the person is asked about before it goes. */
    private var deleting: SavedSetup? = null
    /** Where the search or a group chip narrows the list: 0 is everything, 1 the setups, then the groups. */
    private var filter = ALL
    private var query = ""

    private val body = context.column()
    private val search = field(R.string.search_hint, EditorInfo.IME_ACTION_SEARCH)
    private val clear = context.iconButton(R.drawable.ic_close, context.getString(R.string.search_clear))
    private val nameBar = context.row()
    private val name = field(R.string.setup_name, EditorInfo.IME_ACTION_DONE)
    private val save = context.pill(context.getString(R.string.save))
    private val list = ListView(context)
    private val adapter = Rows()
    private val titles = listOf(R.string.group_all, R.string.group_setups) + RefreshPresets.groups.map { it.title }
    private val filters: Choices<Int>
    private val keyboardWatcher = ViewTreeObserver.OnGlobalLayoutListener {
        // A hidden view is not measured, so asking for it would go on forever.
        if (isShown && keyboardEdges() != Edges(body.paddingLeft, body.paddingTop, body.paddingRight, body.paddingBottom)) {
            requestLayout()
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.BACKGROUND)
        isClickable = true
        // Takes the focus itself, so the search field doesn't, which would call up the keyboard.
        isFocusableInTouchMode = true
        accessibilityPaneTitle = context.getString(R.string.presets_title)
        addView(body, params(MATCH, MATCH))

        val head = context.row()
        head.setPadding(0, dp(4), dp(16), dp(4))
        val back = context.iconButton(R.drawable.ic_back, context.getString(R.string.back))
        back.setOnClickListener { onClose() }
        head.addView(back, params(dp(56), dp(48)))
        head.addView(search, params(0, dp(48), 1f))
        clear.setOnClickListener { search.setText("") }
        clear.visibility = GONE
        head.addView(clear, params(dp(48), dp(48)))
        body.addView(head, params(MATCH, WRAP))

        val chips = context.row().apply { setPadding(dp(16), 0, dp(16), 0) }
        filters = Choices(
            context.getString(R.string.group),
            { context.getString(titles[it]) },
            { index, _ -> showGroup(index) },
            chips,
        )
        body.addView(sideScroller(chips), params(MATCH, WRAP))
        buildNameBar()

        list.divider = ColorDrawable(Palette.RAISED)
        list.dividerHeight = dp(1)
        list.adapter = adapter
        list.itemsCanFocus = true
        list.setOnItemClickListener { _, _, position, _ -> (rows[position] as? Row.Rate)?.let { onPick(it.preset) } }
        body.addView(list, params(MATCH, 0, 1f))

        search.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) hideKeyboard()
            action == EditorInfo.IME_ACTION_SEARCH
        }
        search.addTextChangedListener(onChange { text ->
            // Someone who searches wants everything there is, whichever group was open.
            if (query.isBlank() && text.isNotBlank()) filter = ALL
            query = text
            clear.shown(text.isNotEmpty())
            showGroup(filter)
        })
        showGroup(ALL)
    }

    private fun buildNameBar() {
        nameBar.setPadding(dp(16), dp(4), dp(16), dp(4))
        nameBar.addView(name, params(0, dp(48), 1f).apply { marginEnd = dp(8) })
        nameBar.addView(save)
        val cancel = context.iconButton(R.drawable.ic_close, context.getString(R.string.cancel))
        cancel.setOnClickListener { closeNameBar() }
        nameBar.addView(cancel, params(dp(48), dp(48)))
        nameBar.visibility = GONE
        body.addView(nameBar, params(MATCH, WRAP))
        name.filters = arrayOf(InputFilter.LengthFilter(MAX_NAME))
        name.addTextChangedListener(onChange { showSaveButton() })
        name.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE && save.isEnabled) save.performClick()
            action == EditorInfo.IME_ACTION_DONE
        }
        save.setOnClickListener { saveAs(name.text.trim().toString()) }
    }

    /** Shows the setups in [state] and marks its refresh rate. */
    fun render(state: UiState) {
        if (state.setups == setups && state.refreshHz == current) return
        setups = state.setups
        current = state.refreshHz
        if (deleting !in setups) deleting = null
        showSaveButton()
        update()
    }

    fun open(hz: Double) {
        current = hz
        deleting = null
        search.setText("")
        closeNameBar()
        showGroup(filter)
        // Saved setups stay in view. Without any, the rate in use is the best place to start.
        val chosen = rows.indexOfFirst { it is Row.Rate && sameRefresh(it.preset.hz, hz) }
        if (chosen > TOP_ROWS && setups.isEmpty()) scrollTo(chosen)
    }

    private fun showGroup(index: Int) {
        filter = index
        deleting = null
        update()
        scrollTo(0)
    }

    /** Fills the list again and keeps its place. */
    private fun update() {
        filters.render(titles.indices.toList(), filter) { true }
        rows = buildList {
            if (filter == ALL || filter == SETUPS) addSetups()
            RefreshPresets.groups.forEachIndexed { index, group ->
                if (filter != ALL && filter != index + FIRST_GROUP) return@forEachIndexed
                val title = context.getString(group.title)
                val found = group.presets.filter { RefreshPresets.matches(query, "${it.label} $title", it.hz) }
                if (filter == ALL && found.isNotEmpty()) add(Row.Heading(title))
                found.mapTo(this) { Row.Rate(it) }
            }
            if (isEmpty()) add(Row.Empty)
        }
        adapter.notifyDataSetChanged()
    }

    private fun MutableList<Row>.addSetups() {
        val title = context.getString(R.string.group_setups)
        val found = setups.filter { RefreshPresets.matches(query, "${it.name} $title", it.refreshHz) }
        val saving = query.isBlank() && nameBar.visibility != VISIBLE
        if (filter == ALL && (saving || found.isNotEmpty())) add(Row.Heading(title))
        if (saving) add(Row.Save(suggestedName()))
        found.mapTo(this) { Row.Setup(it) }
    }

    private fun suggestedName(): String {
        val plain = RefreshPresets.nearest(current)?.label
            ?: context.getString(R.string.setup_name_plain, formatHz(current, 2))
        val taken = setups.map { it.name }
        return if (plain !in taken) plain
        else generateSequence(2) { it + 1 }.map { context.getString(R.string.setup_name_again, plain, it) }.first { it !in taken }
    }

    private fun saveAs(name: String) {
        closeNameBar()
        onSave(name)
        // The new one goes on top.
        scrollTo(0)
    }

    private fun openNameBar(suggestion: String) {
        name.setText(suggestion)
        name.setSelection(name.length())
        nameBar.shown(true)
        update()
        name.requestFocus()
        keyboard().showSoftInput(name, 0)
    }

    private fun closeNameBar() {
        hideKeyboard()
        if (nameBar.visibility == GONE) return
        nameBar.shown(false)
        update()
    }

    private fun showSaveButton() {
        val typed = name.text.trim().toString()
        save.enable(typed.isNotEmpty())
        save.show(context.getString(if (setups.any { it.name == typed }) R.string.replace else R.string.save))
    }

    /** Leaves room for a heading above, which the list itself skips as it can't be picked. */
    private fun scrollTo(row: Int) = list.setSelectionFromTop(row, dp(56))

    // region Keyboard

    private fun keyboard() = context.getSystemService(InputMethodManager::class.java)

    fun hideKeyboard() {
        requestFocus()
        keyboard().hideSoftInputFromWindow(windowToken, 0)
    }

    /**
     * The part of this view, inside its own padding, that the keyboard covers. The keyboard always comes
     * up at the phone's bottom edge, which is at the side when the phone is held sideways.
     */
    private fun keyboardEdges(): Edges {
        val covered = rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
        val held = edgesAsHeld(Edges(bottom = covered), quarterTurn(-rotation.toInt()))
        return Edges(
            (held.left - paddingLeft).coerceAtLeast(0),
            (held.top - paddingTop).coerceAtLeast(0),
            (held.right - paddingRight).coerceAtLeast(0),
            (held.bottom - paddingBottom).coerceAtLeast(0),
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val edges = keyboardEdges()
        body.setPadding(edges.left, edges.top, edges.right, edges.bottom)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalLayoutListener(keyboardWatcher)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalLayoutListener(keyboardWatcher)
        super.onDetachedFromWindow()
    }

    override fun setVisibility(visibility: Int) {
        // While still visible, as a hidden view can't take the focus back.
        if (visibility != VISIBLE) closeNameBar()
        super.setVisibility(visibility)
    }

    /**
     * Text selection opens handles and menus in windows of their own, which ignore the turn of this
     * view, so both are kept away. What is typed here is short enough to do without.
     */
    private fun field(hint: Int, action: Int) = EditText(context).apply {
        background = rounded(Palette.RAISED, dp(12).toFloat())
        style(16f)
        setHint(hint)
        setHintTextColor(Palette.MUTED)
        setPadding(dp(14), 0, dp(14), 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        customSelectionActionModeCallback = NoActionMode
        customInsertionActionModeCallback = NoActionMode
        setOnLongClickListener { true }
        val handle = GradientDrawable().apply { setColor(Color.TRANSPARENT); setSize(1, 1) }
        setTextSelectHandle(handle)
        setTextSelectHandleLeft(handle)
        setTextSelectHandleRight(handle)
    }

    private object NoActionMode : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu) = false
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
        override fun onDestroyActionMode(mode: ActionMode) = Unit
    }

    private fun onChange(action: (String) -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(text: Editable) = action(text.toString())
    }

    // endregion

    private inner class Rows : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 5
        override fun getItemViewType(position: Int) = when (rows[position]) {
            is Row.Heading -> 0
            is Row.Rate -> 1
            is Row.Save -> 2
            is Row.Setup -> 3
            Row.Empty -> 4
        }
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = rows[position].let { it !is Row.Heading && it != Row.Empty }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is Row.Heading -> (convertView as? TextView ?: heading()).apply { text = row.text }
                is Row.Rate -> rate(convertView as? LinearLayout ?: rateRow(), row.preset)
                is Row.Save -> (convertView as? SetupView ?: SetupView()).apply { showSave(row.name) }
                is Row.Setup -> (convertView as? SetupView ?: SetupView()).apply { showSetup(row.setup) }
                Row.Empty -> convertView ?: context.label(context.getString(R.string.search_empty), 15f).apply {
                    setPadding(dp(16), dp(24), dp(16), dp(24))
                }
            }

        private fun heading() = context.label(sp = 13f, color = Palette.ACCENT).apply {
            setPadding(dp(16), dp(16), dp(16), dp(6))
            isAccessibilityHeading = true
        }

        private fun rateRow() = context.row().apply {
            minimumHeight = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(context.label(sp = 15f, color = Palette.TEXT), params(0, WRAP, 1f).apply { marginEnd = dp(12) })
            addView(context.label(sp = 15f))
        }

        private fun rate(view: LinearLayout, preset: RefreshPreset): View {
            val chosen = sameRefresh(preset.hz, current)
            val name = view.getChildAt(0) as TextView
            val hz = view.getChildAt(1) as TextView
            name.text = preset.label
            name.setTextColor(if (chosen) Palette.ACCENT else Palette.TEXT)
            hz.text = context.getString(R.string.hz_value, formatHz(preset.hz, 2))
            hz.setTextColor(if (chosen) Palette.ACCENT else Palette.MUTED)
            return view
        }
    }

    /** A title with a line under it that can be tapped, and up to two buttons beside it. */
    private inner class SetupView : LinearLayout(context) {
        private val title = context.label(sp = 15f, color = Palette.TEXT)
        private val details = context.label()
        private val main = context.column()
        private val pill = context.pill("")
        private val keep = context.pill(context.getString(R.string.keep))
        private val bin = context.iconButton(R.drawable.ic_delete, "")

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            main.setPadding(dp(16), dp(8), dp(8), dp(8))
            main.minimumHeight = dp(56)
            main.gravity = Gravity.CENTER_VERTICAL
            main.addView(title)
            main.addView(details)
            addView(main, params(0, WRAP, 1f))
            addView(pill, params(WRAP, WRAP).apply { marginEnd = dp(8) })
            addView(keep, params(WRAP, WRAP).apply { marginEnd = dp(8) })
            addView(bin, params(dp(56), dp(56)))
        }

        fun showSave(name: String) {
            show(context.getString(R.string.setup_save), context.getString(R.string.setup_save_as, name)) { saveAs(name) }
            title.setTextColor(Palette.ACCENT)
            showButtons(change = true)
            pill.text = context.getString(R.string.setup_change_name)
            pill.setOnClickListener { openNameBar(name) }
        }

        fun showSetup(setup: SavedSetup) {
            title.setTextColor(Palette.TEXT)
            if (setup == deleting) {
                show(context.getString(R.string.setup_delete_question, setup.name), "", null)
                showButtons(change = true, confirm = true)
                pill.text = context.getString(R.string.delete)
                pill.setOnClickListener { onDelete(setup) }
                keep.setOnClickListener { deleting = null; adapter.notifyDataSetChanged() }
                return
            }
            show(setup.name, describe(setup)) { onUse(setup) }
            showButtons(bin = true)
            bin.contentDescription = context.getString(R.string.setup_delete, setup.name)
            bin.setOnClickListener { deleting = setup; adapter.notifyDataSetChanged() }
        }

        private fun show(text: String, under: String, onTap: (() -> Unit)?) {
            title.text = text
            details.text = under
            details.shown(under.isNotEmpty())
            main.setOnClickListener { onTap?.invoke() }
            main.isClickable = onTap != null
            main.isFocusable = onTap != null
            main.background =
                if (onTap == null) null
                else RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), null, ColorDrawable(Color.WHITE))
        }

        private fun showButtons(change: Boolean = false, confirm: Boolean = false, bin: Boolean = false) {
            pill.shown(change)
            keep.shown(confirm)
            this.bin.shown(bin)
        }
    }

    private fun describe(setup: SavedSetup): String {
        val iso = if (setup.isoAuto) context.getString(R.string.iso_auto) else setup.iso.toString()
        val text = context.getString(R.string.setup_details, formatHz(setup.refreshHz, 2), setup.outputRate.fps, iso)
        val look = setup.preset?.takeIf { it != LookPreset.NATURAL } ?: return text
        return context.getString(R.string.setup_details_look, text, look.label)
    }

    private companion object {
        const val ALL = 0
        const val SETUPS = 1
        const val FIRST_GROUP = 2
        /** Rows that are in sight without scrolling, on top. */
        const val TOP_ROWS = 8
        const val MAX_NAME = 40
    }
}
