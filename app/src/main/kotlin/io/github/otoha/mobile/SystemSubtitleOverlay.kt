package io.github.otoha.mobile

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Owns a movable caption window for the duration of cross-app subtitle mode. */
internal class SystemSubtitleOverlay(
    context: Context,
    initialPosition: SubtitleOverlayPosition? = null,
    private val onPositionChanged: (SubtitleOverlayPosition) -> Unit = {},
    private val onDisable: () -> Unit,
) : AutoCloseable {
    private val ui = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val displays = requireNotNull(context.getSystemService(DisplayManager::class.java))
        val display = requireNotNull(displays.getDisplay(Display.DEFAULT_DISPLAY))
        context.createDisplayContext(display).createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else context
    private val windows = requireNotNull(ui.getSystemService(WindowManager::class.java))
    private val appOps = requireNotNull(context.getSystemService(AppOpsManager::class.java))
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var attached = false
    private val permissionChanged = AppOpsManager.OnOpChangedListener { _, _ ->
        handler.post { if (!closed && !Settings.canDrawOverlays(ui)) disable() }
    }
    private val params = LayoutParams(
        LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        if (initialPosition != null) {
            val metrics = ui.resources.displayMetrics
            x = (initialPosition.xFraction.coerceIn(-1f, 1f) * (metrics.widthPixels / 2f)).roundToInt()
            y = (initialPosition.yFraction.coerceIn(0f, 1f) * metrics.heightPixels)
                .roundToInt()
                .coerceIn(0, (metrics.heightPixels - dp(48)).coerceAtLeast(0))
        } else {
            y = dp(80)
        }
    }
    private val label = TextView(ui).apply {
        setTextColor(Color.WHITE)
        textSize = 16f
        gravity = Gravity.CENTER
        maxLines = 6
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(12), dp(6), 0, dp(6))
        minHeight = dp(48)
    }
    private val caption = LinearLayout(ui).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.argb(228, 22, 22, 22))
        }
        addView(label, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 1f))
        addView(ImageButton(ui).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.WHITE)
            contentDescription = "关闭悬浮字幕"
            setOnClickListener { disable() }
        }, dp(48), dp(48))
    }

    init {
        enableDragging()
        appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, permissionChanged)
    }

    /** Updates the caption, detaching the window during silence. */
    fun show(text: String) {
        if (!Settings.canDrawOverlays(ui)) {
            disable()
            return
        }
        if (text.isEmpty()) {
            hide()
            return
        }
        label.text = text
        if (attached) return
        try {
            windows.addView(caption, params)
            attached = true
        } catch (e: WindowManager.BadTokenException) {
            // Permission can change between canDrawOverlays() and addView().
            Log.w("SystemSubtitleOverlay", "System rejected the caption window", e)
            disable()
        } catch (e: SecurityException) {
            Log.w("SystemSubtitleOverlay", "Permission denied for caption window", e)
            disable()
        }
    }

    // The text is a drag surface. The separate close button handles taps.
    @SuppressLint("ClickableViewAccessibility")
    private fun enableDragging() {
        var startX = 0f
        var startY = 0f
        var moved = false
        label.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX - params.x
                    startY = event.rawY + params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val metrics = ui.resources.displayMetrics
                    val limitX = ((metrics.widthPixels - caption.width) / 2).coerceAtLeast(0)
                    val limitY = (metrics.heightPixels - caption.height).coerceAtLeast(0)
                    val nextX = (event.rawX - startX).roundToInt().coerceIn(-limitX, limitX)
                    val nextY = (startY - event.rawY).roundToInt().coerceIn(0, limitY)
                    if (nextX != params.x || nextY != params.y) moved = true
                    params.x = nextX
                    params.y = nextY
                    if (attached) windows.updateViewLayout(caption, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val metrics = ui.resources.displayMetrics
                        val halfWidth = (metrics.widthPixels / 2f).coerceAtLeast(1f)
                        val height = metrics.heightPixels.toFloat().coerceAtLeast(1f)
                        onPositionChanged(
                            SubtitleOverlayPosition(
                                xFraction = (params.x / halfWidth).coerceIn(-1f, 1f),
                                yFraction = (params.y / height).coerceIn(0f, 1f),
                            ),
                        )
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int) = (value * ui.resources.displayMetrics.density).roundToInt()

    private fun disable() {
        hide()
        onDisable()
    }

    private fun hide() {
        if (attached) {
            windows.removeViewImmediate(caption)
            attached = false
        }
    }

    override fun close() {
        closed = true
        appOps.stopWatchingMode(permissionChanged)
        hide()
    }
}
