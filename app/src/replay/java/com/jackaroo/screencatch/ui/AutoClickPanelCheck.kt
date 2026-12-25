package com.jackaroo.screencatch.ui

import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.Switch
import android.widget.TextView
import com.jackaroo.screencatch.R
import com.jackaroo.screencatch.databinding.ActivityMainBinding
import com.jackaroo.screencatch.model.AutoClickTarget
import java.io.File
import java.util.concurrent.FutureTask

/** Offscreen production layouts and disabled input boundary. No service enablement or gesture. */
internal fun checkAutoClickPanel(instrumentation: Instrumentation) {
    val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_DeviceDefault)
    val test = FutureTask<Unit> {
        val info = context.packageManager.getServiceInfo(
            ComponentName(context, DiscardClickService::class.java), PackageManager.GET_META_DATA)
        check(info.exported && info.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE")
        val xml = context.resources.getXml(info.metaData.getInt("android.accessibilityservice"))
        xml.use {
            while (it.eventType != org.xmlpull.v1.XmlPullParser.START_TAG) it.next()
            val ns = "http://schemas.android.com/apk/res/android"
            check(it.getAttributeBooleanValue(ns, "canPerformGestures", false))
            check(it.getAttributeBooleanValue(ns, "canRetrieveWindowContent", false))
            check(it.getAttributeValue(ns, "packageNames") == DiscardClickService.WEPLAY_PACKAGE)
        }
        check(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).resolveActivity(context.packageManager) != null)
        check(!DiscardClickService.isConnected)
        val target = AutoClickTarget(540f, 1870f, SystemClock.elapsedRealtime(), 1080, 2400)
        check(DiscardClickService.tryTap(target) { false }.contains("Android"))
        val main = ActivityMainBinding.inflate(LayoutInflater.from(context))
        check(main.start.text.toString() == "Старт" && main.stop.text.toString() == "Стоп")
        check(main.autoclickSettings.text.isNotBlank())
        val menu = LayoutInflater.from(context).inflate(R.layout.overlay_menu, null)
        val toggle = menu.findViewById<Switch>(R.id.menu_autoclick)
        check(!toggle.isChecked)
        check(toggle.text.toString().contains("Сбросить все"))
        var changed = 0
        toggle.setOnCheckedChangeListener { _, _ -> changed++ }
        toggle.performClick()
        check(toggle.isChecked && changed == 1)
        toggle.performClick()
        check(!toggle.isChecked && changed == 2)
        val status = menu.findViewById<TextView>(R.id.menu_autoclick_status)
        status.text = "Включите службу в настройках Android."
        val density = context.resources.displayMetrics.density
        val w = (320 * density).toInt()
        menu.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val h = menu.measuredHeight
        menu.layout(0, 0, w, h)
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            menu.draw(Canvas(image))
            File(context.filesDir, "autoclick-menu.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally { image.recycle() }
        for (view in listOf(toggle, status, menu.findViewById<View>(R.id.menu_accessibility))) {
            check(view.top >= menu.paddingTop && view.bottom <= h - menu.paddingBottom) {
                "Menu clipped view=${view.id} top=${view.top} bottom=${view.bottom} " +
                    "height=$h padding=${menu.paddingTop}/${menu.paddingBottom} density=$density"
            }
        }
        check(toggle.layout.getEllipsisCount(0) == 0)
    }
    instrumentation.runOnMainSync(test)
    test.get()
}
