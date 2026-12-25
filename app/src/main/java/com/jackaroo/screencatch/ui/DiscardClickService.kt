package com.jackaroo.screencatch.ui

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.jackaroo.screencatch.model.AutoClickTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One input attempt; its callback never establishes a play or changes remaining. */
class DiscardClickService : AccessibilityService() {
    private var interrupted = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        interrupted = false
        connected = this
        mutableStatus.value = WAITING
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        interrupted = true
        mutableStatus.value = "Служба прервана. Выключите и включите её в Android."
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        interrupted = true
        if (connected === this) {
            connected = null
            mutableStatus.value = "Включите службу в настройках Android."
        }
    }

    private fun tap(target: AutoClickTarget, allowed: () -> Boolean): String {
        if (interrupted) return status.value
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, false) || !allowed()) {
            return "Автоклик приостановлен."
        }
        val size = screenSize()
        if (!validAutoClickTarget(target, SystemClock.elapsedRealtime(), size.first, size.second)) {
            return "Кадр устарел или размер экрана изменился. Нажмите вручную."
        }
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (power?.isInteractive != true || keyguard?.isKeyguardLocked != false) {
            return "Экран заблокирован."
        }
        val gesture = GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(Path().apply { moveTo(target.x, target.y) }, 0L, 60L),
        ).build()
        // The callback is synchronous on Main: there is no queued target to survive a stop or menu.
        if (!isWePlayAt(target.x.toInt(), target.y.toInt())) {
            return "WePlay не на переднем плане или кнопка перекрыта. Нажмите вручную."
        }
        val finalSize = screenSize()
        if (!allowed() || !getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, false) ||
            !validAutoClickTarget(target, SystemClock.elapsedRealtime(), finalSize.first, finalSize.second)) {
            return "Автоклик приостановлен."
        }
        return try {
            val sent = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (connected === this@DiscardClickService && !interrupted) {
                        mutableStatus.value = "Нажатие выполнено. Ожидаю сброса карт."
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (connected === this@DiscardClickService) {
                        mutableStatus.value = "Нажатие отменено. Нажмите кнопку вручную."
                    }
                }
            }, null)
            if (sent) "Нажатие отправлено. Ожидаю сброса карт."
            else "Не удалось нажать. Нажмите кнопку вручную."
        } catch (_: RuntimeException) {
            "Не удалось нажать. Нажмите кнопку вручную."
        }
    }

    private fun isWePlayAt(x: Int, y: Int): Boolean {
        val active = rootInActiveWindow ?: return false
        val activeId = try {
            if (active.packageName?.toString() != WEPLAY_PACKAGE) return false
            active.windowId
        } finally {
            @Suppress("DEPRECATION")
            active.recycle()
        }
        val current = windows
        return try {
            val game = current.firstOrNull {
                it.id == activeId && it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
            } ?: return false
            val gameBounds = Rect().also { game.getBoundsInScreen(it) }
            if (!gameBounds.contains(x, y)) return false
            // A system dialog, keyboard, notification shade or another overlay can intercept input.
            current.none { window ->
                window.id != game.id && window.layer >= game.layer &&
                    Rect().also { window.getBoundsInScreen(it) }.contains(x, y)
            }
        } finally {
            @Suppress("DEPRECATION")
            current.forEach { it.recycle() }
        }
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> {
        val manager = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return manager.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        }
        val metrics = android.util.DisplayMetrics()
        manager.defaultDisplay.getRealMetrics(metrics)
        return metrics.widthPixels to metrics.heightPixels
    }

    companion object {
        internal const val PREFS = "roi"
        internal const val KEY_ENABLED = "autoclick_enabled"
        internal const val WEPLAY_PACKAGE = "com.wejoy.weplay.ru"
        private const val WAITING = "Ожидаю подтверждённую кнопку «Сбросить все»."
        private var connected: DiscardClickService? = null
        private val mutableStatus = MutableStateFlow("Включите службу в настройках Android.")
        internal val status: StateFlow<String> = mutableStatus
        internal val isConnected: Boolean get() = connected?.interrupted == false

        internal fun tryTap(target: AutoClickTarget, allowed: () -> Boolean): String {
            val service = connected ?: return "Включите службу в настройках Android."
            return try {
                service.tap(target, allowed)
            } catch (_: RuntimeException) {
                "Служба недоступна. Нажмите кнопку вручную."
            }.also { mutableStatus.value = it }
        }

        internal fun openSettings(context: Context) {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}

/** Reject stale, future, rotated and non-finite screen coordinates at the input boundary. */
internal fun validAutoClickTarget(target: AutoClickTarget, now: Long, width: Int, height: Int): Boolean =
    target.capturedAtMs > 0 && now >= target.capturedAtMs && now - target.capturedAtMs <= 1_000L &&
        width > 0 && height > 0 && target.screenWidth == width && target.screenHeight == height &&
        target.x.isFinite() && target.y.isFinite() &&
        target.x >= 0 && target.x < width && target.y >= 0 && target.y < height
