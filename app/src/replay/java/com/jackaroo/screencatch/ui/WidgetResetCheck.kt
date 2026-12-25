package com.jackaroo.screencatch.ui

import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import com.jackaroo.screencatch.AppGraph
import com.jackaroo.screencatch.model.CenterCard
import com.jackaroo.screencatch.model.FrameReading
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.Suit
import com.jackaroo.screencatch.vision.FrameEvents
import java.util.concurrent.FutureTask

/** Real service lifecycle callbacks in the isolated process; no window, capture or gesture. */
internal fun checkWidgetReset(instrumentation: Instrumentation) {
    val test = FutureTask<Unit> {
        val context = instrumentation.targetContext
        OverlayService.migrateRoi(context)
        val prefs = context.getSharedPreferences("roi", Context.MODE_PRIVATE)
        val saved = prefs.all.toMap()
        val tracker = AppGraph.tracker
        val events = AppGraph.analyzer.javaClass.getDeclaredField("events").run {
            isAccessible = true
            get(AppGraph.analyzer) as FrameEvents
        }
        val attach = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
            .apply { isAccessible = true }
        fun create() = OverlayService().also {
            attach.invoke(it, context)
            it.onCreate()
        }
        fun fresh() {
            val state = tracker.state.value
            check(state.round == 1 && !state.isSynced && state.handRanks.isEmpty()) { state }
            check(state.totalLeft == 52 && state.remaining.values.all { it == 4 }) { state }
            check(prefs.all == saved) { "Widget reset changed saved settings" }
        }
        val ten = CenterCard(Rank.TEN, Suit.SPADES)
        fun showTen() = repeat(2) { events.centerCard(ten) }
        fun showFive() = repeat(2) { events.hand(List(5) { Rank.JACK }) }
        fun banner() = events.frame(FrameReading(null, null, false, tenDiscardVisible = true))

        // A missed old destruction must not leak its R3, hand or seen center into creation.
        showFive()
        showTen()
        tracker.adjustCard(Rank.ACE, -2)
        check(tracker.state.value.round == 3 && tracker.state.value.totalLeft == 49)
        var service: OverlayService? = null
        try {
            service = create()
            fresh()
            showTen()
            showTen()
            check(tracker.state.value.totalLeft == 51) { "Old center was suppressed or counted twice" }
            showFive()
            showFive()
            check(tracker.state.value.round == 3 && tracker.state.value.totalLeft == 51) {
                "Fresh initial five must establish R3 without restoring the seen center"
            }
            service.onDestroy()
            service = null
            fresh()

            service = create()
            fresh()
            repeat(2) { banner() }
            check(tracker.state.value.totalLeft == 51)
            service.onDestroy()
            service = null
            fresh()

            service = create()
            repeat(2) { banner() }
            check(tracker.state.value.totalLeft == 51) { "Old Ten banner survived widget reset" }
            service.onDestroy()
            service = null
            fresh()
        } finally {
            service?.onDestroy()
        }
    }
    instrumentation.runOnMainSync(test)
    test.get()
}
