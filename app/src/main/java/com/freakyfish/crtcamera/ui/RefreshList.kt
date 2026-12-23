package com.freakyfish.crtcamera.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.RefreshPreset

/** Full-screen list of known refresh rates, with buttons on top to show one group only. */
internal class RefreshList(
    context: Context,
    private val onPick: (RefreshPreset) -> Unit,
    onClose: () -> Unit,
) : LinearLayout(context) {
    /** Group titles are strings, rates are [RefreshPreset]. */
    private var rows: List<Any> = emptyList()
    private var current = 0.0
    /** 0 shows everything, else one more than the index of the group. */
    private var filter = 0
    private val list = ListView(context)
    private val adapter = Rows()
    private val titles = listOf(R.string.group_all) + RefreshPresets.groups.map { it.title }
    private val filters: Choices<Int>

    init {
        orientation = VERTICAL
        setBackgroundColor(Palette.BACKGROUND)
        isClickable = true

        val head = context.row()
        val back = context.iconButton(R.drawable.ic_back, context.getString(R.string.back))
        back.setOnClickListener { onClose() }
        head.addView(back, params(dp(56), dp(56)))
        head.addView(context.label(context.getString(R.string.presets_title), 18f, Palette.TEXT), params(0, WRAP, 1f))
        addView(head, params(MATCH, WRAP))

        val chips = context.row().apply { setPadding(dp(16), 0, dp(16), 0) }
        filters = Choices(
            context.getString(R.string.group),
            { context.getString(titles[it]) },
            { index, _ -> showGroup(index) },
            chips,
        )
        addView(sideScroller(chips), params(MATCH, WRAP))

        list.divider = ColorDrawable(Palette.RAISED)
        list.dividerHeight = dp(1)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> (rows[position] as? RefreshPreset)?.let(onPick) }
        addView(list, params(MATCH, 0, 1f))
        showGroup(0)
    }

    fun open(hz: Double) {
        current = hz
        showGroup(filter)
        val chosen = rows.indexOfFirst { it is RefreshPreset && sameRefresh(it.hz, hz) }
        if (chosen >= 0) scrollTo(chosen)
    }

    private fun showGroup(index: Int) {
        filter = index
        val groups = RefreshPresets.groups
        rows = if (index == 0) {
            groups.flatMap { listOf<Any>(context.getString(it.title)) + it.presets }
        } else {
            groups[index - 1].presets
        }
        filters.render(titles.indices.toList(), index) { true }
        adapter.notifyDataSetChanged()
        scrollTo(if (index == 0) 1 else 0)
    }

    /** Leaves room for a heading above, which the list itself skips as it can't be picked. */
    private fun scrollTo(row: Int) = list.setSelectionFromTop(row, dp(56))

    private inner class Rows : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is RefreshPreset) 1 else 0
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = rows[position] is RefreshPreset

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is RefreshPreset -> rate(convertView as? LinearLayout ?: rateRow(), row)
                else -> (convertView as? TextView ?: heading()).apply { text = row as String }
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
}
