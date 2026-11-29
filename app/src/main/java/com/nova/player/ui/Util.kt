package com.nova.player.ui

import android.content.Context
import android.view.View
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun View.focusScale(scale: Float = 1.06f) {
    setOnFocusChangeListener { v, has -> v.animateFocus(has, scale) }
}

fun View.animateFocus(has: Boolean, scale: Float = 1.06f) {
    val s = if (has) scale else 1f
    animate().scaleX(s).scaleY(s).setDuration(140).start()
    translationZ = if (has) 12f else 0f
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

private val hm = SimpleDateFormat("HH:mm", Locale.GERMANY)
fun clock(ms: Long): String = hm.format(Date(ms))

fun formatDate(ms: Long): String = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY).format(Date(ms))

fun View.visible(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}
