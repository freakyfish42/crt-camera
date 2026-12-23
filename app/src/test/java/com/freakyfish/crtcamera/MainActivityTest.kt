package com.freakyfish.crtcamera

import android.widget.Button
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityTest {
    @Test
    fun opensAndStepsTheRefreshRate() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val refresh = activity.findViewById<TextView>(R.id.refresh)
        assertEquals("50.00 Hz", refresh.text.toString())

        activity.findViewById<Button>(R.id.presetNtsc).performClick()
        repeat(3) { activity.findViewById<Button>(R.id.plusFine).performClick() }
        assertEquals("59.97 Hz", refresh.text.toString())

        activity.findViewById<Button>(R.id.copyReport).performClick()
        controller.pause().stop().destroy()
    }
}
