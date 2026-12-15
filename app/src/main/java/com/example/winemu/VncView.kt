package com.example.winemu

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/** Mostra lo schermo della VM; il tocco funziona come mouse (tablet USB = coordinate assolute). */
class VncView(context: Context) : View(context) {
    var client: VncClient? = null
    var rightClickNext = false

    private val lock = Any()
    private var bitmap: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()
    private var scale = 1f
    private var offX = 0f
    private var offY = 0f
    private var mask = 0

    init {
        setBackgroundColor(Color.BLACK)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun resizeFb(w: Int, h: Int) {
        synchronized(lock) { bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
        postInvalidate()
    }

    fun update(x: Int, y: Int, w: Int, h: Int, px: IntArray) {
        synchronized(lock) { bitmap?.setPixels(px, 0, w, x, y, w, h) }
        postInvalidate()
    }

    fun showKeyboard() {
        requestFocus()
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(this, 0)
    }

    override fun onDraw(canvas: Canvas) {
        synchronized(lock) {
            val bmp = bitmap ?: return
            scale = minOf(width / bmp.width.toFloat(), height / bmp.height.toFloat())
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            offX = (width - dw) / 2f
            offY = (height - dh) / 2f
            dst.set(offX, offY, offX + dw, offY + dh)
            canvas.drawBitmap(bmp, null, dst, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val bmp = bitmap ?: return true
        val fx = ((e.x - offX) / scale).toInt().coerceIn(0, bmp.width - 1)
        val fy = ((e.y - offY) / scale).toInt().coerceIn(0, bmp.height - 1)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mask = if (rightClickNext) 4 else 1
                rightClickNext = false
                client?.pointer(mask, fx, fy)
            }
            MotionEvent.ACTION_MOVE -> client?.pointer(mask, fx, fy)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                client?.pointer(0, fx, fy)
                mask = 0
            }
        }
        return true
    }

    // --- tastiera ---
    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_NULL
        return BaseInputConnection(this, false)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = sendKey(event, true)
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = sendKey(event, false)

    private fun sendKey(e: KeyEvent, down: Boolean): Boolean {
        val ks = when (e.keyCode) {
            KeyEvent.KEYCODE_DEL -> 0xFF08
            KeyEvent.KEYCODE_ENTER -> 0xFF0D
            KeyEvent.KEYCODE_TAB -> 0xFF09
            KeyEvent.KEYCODE_ESCAPE -> 0xFF1B
            KeyEvent.KEYCODE_FORWARD_DEL -> 0xFFFF
            KeyEvent.KEYCODE_DPAD_LEFT -> 0xFF51
            KeyEvent.KEYCODE_DPAD_UP -> 0xFF52
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0xFF53
            KeyEvent.KEYCODE_DPAD_DOWN -> 0xFF54
            KeyEvent.KEYCODE_SHIFT_LEFT -> 0xFFE1
            KeyEvent.KEYCODE_CTRL_LEFT -> 0xFFE3
            KeyEvent.KEYCODE_ALT_LEFT -> 0xFFE9
            else -> e.unicodeChar
        }
        if (ks == 0) return false
        client?.key(ks, down)
        return true
    }

    fun ctrlAltDel() {
        val c = client ?: return
        for (k in intArrayOf(0xFFE3, 0xFFE9, 0xFFFF)) c.key(k, true)
        for (k in intArrayOf(0xFFFF, 0xFFE9, 0xFFE3)) c.key(k, false)
    }
}
