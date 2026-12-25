package com.jackaroo.screencatch.ui

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View.MeasureSpec
import android.widget.LinearLayout
import com.jackaroo.screencatch.databinding.OverlayPanelBinding
import com.jackaroo.screencatch.domain.DeckTrackerImpl
import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.vision.FrameEvents
import java.io.File
import java.util.concurrent.FutureTask

/** Render the real cells offscreen. Nothing is added to the user's display. */
internal fun checkPanel(instrumentation: Instrumentation) {
    checkWidgetReset(instrumentation)
    checkAutoClickPanel(instrumentation)
    val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_DeviceDefault)
    val tracker = DeckTrackerImpl()
    val events = FrameEvents(tracker)
    val draw = FutureTask<Bitmap> {
        val panel = OverlayPanelBinding.inflate(LayoutInflater.from(context))
        panel.roundBadge.text = "R1?"
        val cells = Rank.entries.map { rank ->
            RankCell(context, rank).also {
                panel.rankRow.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            }
        }
        val metrics = context.resources.displayMetrics
        val w = metrics.widthPixels
        val h = (60 * metrics.density).toInt()
        fun render(): Bitmap {
            cells.forEach { it.render(tracker.state.value) }
            panel.root.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            panel.root.layout(0, 0, w, h)
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { panel.root.draw(Canvas(it)) }
        }

        val initial = render()
        val row = listOf(Rank.TEN, Rank.TEN, Rank.QUEEN, Rank.ACE)
        repeat(2) { events.hand(row) }
        val marked = render()
        check(cells[Rank.TEN.ordinal].text.startsWith("0\n"))
        check(cells[Rank.QUEEN.ordinal].text.startsWith("D\n"))
        cells.forEachIndexed { index, cell ->
            val left = panel.rankRow.left + cell.left
            val top = cell.totalPaddingTop
            var green = 0
            for (x in 0 until cell.width) for (y in 0 until h) {
                val color = marked.getPixel(left + x, y)
                if (color == initial.getPixel(left + x, y)) continue
                check(y < top) { "Label or count moved in cell $index" }
                check(kotlin.math.abs(x - cell.width / 2) <= 3 * metrics.density) { "Off-center dot in cell $index" }
                if (Color.green(color) > Color.red(color)) green++
            }
            val area = green / (metrics.density * metrics.density)
            if (Rank.entries[index] in row) check(area in 15f..30f) { "Expected one dot in cell $index, area=$area" }
            else check(green == 0) { "Unexpected dot in cell $index" }
        }
        repeat(2) { events.hand(row.drop(1)) }
        check(marked.sameAs(render())) { "Removing one of two tens changed the panel" }
        repeat(2) { events.hand(row.drop(2)) }
        val afterTen = render()
        val ten = cells[Rank.TEN.ordinal]
        val x0 = panel.rankRow.left + ten.left
        for (x in 0 until w) for (y in 0 until h) {
            val expected = if (x in x0 until x0 + ten.width) initial else marked
            check(afterTen.getPixel(x, y) == expected.getPixel(x, y)) { "Only the ten dot should disappear" }
        }
        repeat(2) { events.hand(emptyList()) }
        check(initial.sameAs(render())) { "Dots remained after the hand cleared" }
        marked
    }
    instrumentation.runOnMainSync(draw)
    val sample = draw.get()
    File(context.filesDir, "panel.png").outputStream().use { sample.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
