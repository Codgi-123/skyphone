package com.skyphone.overlay.marks

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import com.skyphone.overlay.capture.Geometry
import org.json.JSONObject
import java.lang.ref.WeakReference

/** A single, non-interactive surface shared by the phone and desktop sessions. Main thread only. */
internal class MarkWindow private constructor(private val app: Context) : AutoCloseable {
    companion object {
        private var active: WeakReference<MarkWindow>? = null
        val current: MarkWindow? get() = active?.get()
        fun open(context: Context): MarkWindow? {
            if (current != null || !Settings.canDrawOverlays(context)) return null
            return runCatching { MarkWindow(context.applicationContext) }.getOrNull()?.also { active = WeakReference(it) }
        }
    }
    private val prefs = app.getSharedPreferences("skyphone_prefs", Context.MODE_PRIVATE)
    private val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    private val ctx = app.createDisplayContext(display).createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val board = Board(ctx)
    private val stream = MarkStream()
    init {
        val params = LayoutParams(-1, -1, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE or
            LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply {
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            gravity = Gravity.TOP or Gravity.START
            alpha = minOf(.79f, ctx.getSystemService(InputManager::class.java).maximumObscuringOpacityForTouch)
            title = "Skyphone Marks"
        }
        wm.addView(board, params)
    }
    fun size() = "${board.width} ${board.height}"
    fun accept(msg: JSONObject): Boolean {
        if (current !== this) return false
        val kind = msg.optJSONObject("cmd")?.optString("type").orEmpty()
        if (kind.isNotBlank() && !MarkProtocol.supports(kind)) return false
        if (kind.isNotBlank() && !kind.endsWith(".clear")) {
            val setting = if (kind == "computer.label") "marks_text" else "marks_shapes"
            if (!prefs.getBoolean(setting, true)) return true
        }
        return runCatching { board.accept(msg); true }.getOrDefault(false)
    }
    private fun local(packet: JSONObject): Boolean {
        val geo = Geometry.current(app)
        return accept(packet.put("w", geo.videoW).put("h", geo.videoH))
    }
    fun preview(item: JSONObject) { stream.preview(item)?.let { local(it) } }
    fun ready(id: String, command: JSONObject) = stream.ready(id, command)?.let(::local) == true
    fun clear() {
        stream.reset()
        board.clearMarks()
    }
    override fun close() {
        if (current !== this) return
        active = null
        clear()
        runCatching { wm.removeViewImmediate(board) }
    }
}
