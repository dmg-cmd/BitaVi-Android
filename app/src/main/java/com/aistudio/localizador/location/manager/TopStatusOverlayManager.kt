package com.aistudio.localizador.location.manager

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.aistudio.localizador.MainActivity
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Gestor del indicador flotante superior (Overlay) para segundo plano.
 * Muestra un punto verde muy pequeño cuando el servicio está activo en espera
 * (o tras detener un trayecto) y el tiempo transcurrido cuando hay un trayecto en curso.
 * Degrada en silencio si no se concedió el permiso SYSTEM_ALERT_WINDOW.
 */
class TopStatusOverlayManager(private val context: Context) {

    companion object {
        private const val TAG = "TopStatusOverlay"
        private const val GREEN_ACTIVE = 0xFF22C55E.toInt()
        private const val PILL_BG = 0xCC111827.toInt()
        private const val BORDER_DARK = 0x99000000.toInt()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private var containerView: LinearLayout? = null
    private var dotView: View? = null
    private var timeTextView: TextView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var isAttached = false

    private var currentIsTracking = false
    private var currentElapsedSeconds = 0L
    private var isAppInForeground = false
    private var isServiceAlive = false

    fun updateState(
        serviceAlive: Boolean,
        appInForeground: Boolean,
        isTracking: Boolean,
        elapsedSeconds: Long
    ) {
        isServiceAlive = serviceAlive
        isAppInForeground = appInForeground
        currentIsTracking = isTracking
        currentElapsedSeconds = elapsedSeconds

        mainHandler.post {
            renderOnMainThread()
        }
    }

    fun hideAndRelease() {
        isServiceAlive = false
        mainHandler.post {
            detachInternal()
        }
    }

    private fun canDrawOverlay(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    private fun renderOnMainThread() {
        val shouldShow = isServiceAlive && !isAppInForeground && canDrawOverlay()
        if (!shouldShow) {
            detachInternal()
            return
        }

        ensureAttached()
        if (!isAttached) return

        val dot = dotView ?: return
        val label = timeTextView ?: return
        val container = containerView ?: return

        if (currentIsTracking) {
            // Modo trayecto activo: píldora compacta con punto verde + tiempo transcurrido
            val padH = dp(7)
            val padV = dp(2)
            container.setPadding(padH, padV, padH, padV)
            container.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(PILL_BG)
                setStroke(dp(1), 0x4422C55E)
            }
            dot.layoutParams = (dot.layoutParams as LinearLayout.LayoutParams).apply {
                width = dp(11)
                height = dp(11)
                marginEnd = dp(5)
            }
            dot.requestLayout()
            label.visibility = View.VISIBLE
            label.text = formatCompactElapsed(currentElapsedSeconds)
            container.requestLayout()
        } else {
            // Modo espera / post-stop: solo un punto verde discreto
            container.setPadding(0, 0, 0, 0)
            container.background = null
            dot.layoutParams = (dot.layoutParams as LinearLayout.LayoutParams).apply {
                width = dp(15)
                height = dp(15)
                marginEnd = 0
            }
            dot.requestLayout()
            label.visibility = View.GONE
            container.requestLayout()
        }

        windowParams?.let { params ->
            val targetHeightPx = if (currentIsTracking) dp(20) else dp(15)
            val newY = computeCutoutCenteredY(targetHeightPx)
            if (params.y != newY) {
                params.y = newY
                try {
                    windowManager?.updateViewLayout(container, params)
                } catch (_: Exception) { }
            }
        }
    }

    private fun ensureAttached() {
        if (isAttached || windowManager == null) return

        try {
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(GREEN_ACTIVE)
                    setStroke(dp(1), BORDER_DARK)
                }
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15))
            }

            val label = TextView(context).apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.MONOSPACE
                visibility = View.GONE
                includeFontPadding = false
            }

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(dot)
                addView(label)
                setOnClickListener {
                    val launchIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                    try {
                        context.startActivity(launchIntent)
                    } catch (_: Exception) { }
                }
            }

            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = -dp(46)
                y = computeCutoutCenteredY(dp(15))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            windowManager.addView(container, params)
            containerView = container
            dotView = dot
            timeTextView = label
            windowParams = params
            isAttached = true
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo adjuntar el indicador superior: ${e.message}")
            containerView = null
            dotView = null
            timeTextView = null
            isAttached = false
        }
    }

    private fun detachInternal() {
        if (!isAttached || windowManager == null) return
        try {
            containerView?.let { windowManager.removeViewImmediate(it) }
        } catch (_: Exception) {
        } finally {
            containerView = null
            dotView = null
            timeTextView = null
            windowParams = null
            isAttached = false
        }
    }

    private fun computeCutoutCenteredY(viewHeightPx: Int): Int {
        val wm = windowManager ?: return dp(24)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = wm.currentWindowMetrics.windowInsets
            val topCutout = insets.displayCutout?.boundingRectTop
            val statusTop = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            val barHeight = when {
                topCutout != null && !topCutout.isEmpty -> topCutout.height()
                statusTop > 0 -> statusTop
                else -> dp(48)
            }
            return ((barHeight - viewHeightPx) / 2).coerceAtLeast(dp(4))
        }
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val barHeight = if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(48)
        return ((barHeight - viewHeightPx) / 2).coerceAtLeast(dp(4))
    }

    private fun formatCompactElapsed(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val hr = TimeUnit.SECONDS.toHours(safe)
        val min = TimeUnit.SECONDS.toMinutes(safe) % 60
        val sec = safe % 60
        return if (hr > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hr, min, sec)
        } else {
            String.format(Locale.US, "%02d:%02d", min, sec)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}
