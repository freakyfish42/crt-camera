package com.freakyfish.crtcamera.ui

import android.content.Context
import com.freakyfish.crtcamera.FileSize
import com.freakyfish.crtcamera.OutputRate
import com.freakyfish.crtcamera.R
import com.freakyfish.crtcamera.Resolution
import com.freakyfish.crtcamera.bitRate
import com.freakyfish.crtcamera.megabytesPerMinute
import com.freakyfish.crtcamera.video.Codec

/** What the video file is like. Fixed while recording. */
internal class VideoPage(context: Context, private val actions: UiActions) : Page(context) {
    private val resolutions = Choices<Resolution>(
        text(R.string.resolution), { it.label }, { _, it -> actions.setResolution(it) }, FlowLayout(context),
    )
    private val rates = Choices<OutputRate>(
        text(R.string.output_rate), { it.fps.toString() }, { _, it -> actions.setOutputRate(it) }, FlowLayout(context),
    )
    private val codecs = Choices<Codec>(
        text(R.string.codec), { it.label }, { _, it -> actions.setCodec(it) }, FlowLayout(context),
    )
    private val fileSizes = Choices<FileSize>(
        text(R.string.file_size),
        {
            text(
                when (it) {
                    FileSize.SMALL -> R.string.file_size_small
                    FileSize.MEDIUM -> R.string.file_size_medium
                    FileSize.LARGE -> R.string.file_size_large
                },
            )
        },
        { _, it -> actions.setFileSize(it) },
        FlowLayout(context),
    )
    private val perMinute = context.label()
    private val sound = ToggleRow(context, text(R.string.sound)) { actions.setSound(it) }
    private val microphones = Choices<String>(
        text(R.string.microphone), { it }, { index, _ -> actions.setMicrophone(index) }, FlowLayout(context),
    )
    private val microphoneRow = LabeledRow(context, text(R.string.microphone), microphones.view)

    init {
        add(LabeledRow(context, text(R.string.resolution), resolutions.view))
        add(LabeledRow(context, text(R.string.output_rate), rates.view))
        add(LabeledRow(context, text(R.string.codec), codecs.view))
        add(LabeledRow(context, text(R.string.file_size), fileSizes.view))
        add(perMinute, top = 0)
        add(sound)
        add(microphoneRow)
        val copy = context.pill(text(R.string.copy_report))
        copy.setOnClickListener { actions.copyReport() }
        content.addView(copy, params(WRAP, WRAP, top = dp(8)))
    }

    override fun render(state: UiState, enabled: Enabled) {
        resolutions.render(state.resolutions, state.resolutions.indexOf(state.resolution)) { enabled.setup }
        rates.render(OutputRate.entries, state.outputRate.ordinal) { enabled.setup && it in state.availableRates }
        codecs.render(Codec.entries, state.codec.ordinal) { enabled.setup }
        fileSizes.render(FileSize.entries, state.fileSize.ordinal) { enabled.setup }
        val size = megabytesPerMinute(bitRate(state.resolution, state.outputRate, state.codec, state.fileSize))
        perMinute.text = context.getString(R.string.file_size_per_minute, size)
        sound.render(state.sound, enabled.setup)
        microphoneRow.shown(state.microphones.size > 1)
        microphones.render(state.microphones, state.microphone) { enabled.setup && state.sound }
    }
}
