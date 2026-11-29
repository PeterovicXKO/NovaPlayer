package com.nova.player.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun View.focusScale(scale: Float = 1.06f) {
    setOnFocusChangeListener { v, has -> v.animateFocus(has, scale) }
}

fun View.animateFocus(has: Boolean, scale: Float = 1.06f) {
    val s = if (has) scale else 1f
    animate().scaleX(s).scaleY(s).setDuration(120).start()
}

/** Schneidet die View (z. B. ein Poster) mit runden Ecken zu. */
fun View.rounded(radiusDp: Float) {
    val r = radiusDp * resources.displayMetrics.density
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, r)
        }
    }
    clipToOutline = true
}

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(ms))

fun formatDate(ms: Long): String = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date(ms))

fun View.visible(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}

/** "123456" -> "123 456" */
fun spacedCode(code: String): String =
    if (code.length == 6) code.substring(0, 3) + " " + code.substring(3) else code

fun qrBitmap(text: String, size: Int): Bitmap? = try {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val w = matrix.width
    val h = matrix.height
    val px = IntArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) px[row + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
    }
    Bitmap.createBitmap(px, w, h, Bitmap.Config.RGB_565)
} catch (e: Exception) {
    null
}
