package com.tv.shelf.player.player

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible

/** Says what plays next, counts down to it, and lets the viewer decide sooner. */
class NextUp(context: Context) : LinearLayout(context) {
  private val countdown = text(16f, 0xFFA9B4BB.toInt())
  private val title = text(22f, Color.WHITE).apply {
    maxLines = 2
    ellipsize = TextUtils.TruncateAt.END
    maxWidth = dp(420)
  }
  private val playNow = button("Play now")
  private val stop = button("Stop here")

  init {
    orientation = VERTICAL
    setPadding(dp(24), dp(20), dp(24), dp(20))
    background = GradientDrawable().apply {
      setColor(0xF214181B.toInt())
      cornerRadius = dp(14).toFloat()
    }
    addView(countdown)
    addView(title, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(4) })
    addView(LinearLayout(context).apply {
      addView(playNow)
      addView(stop, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12) })
    }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) })
    isVisible = false
  }

  fun show(kind: String, name: String, onPlay: () -> Unit, onStop: () -> Unit) {
    title.text = name
    playNow.setOnClickListener { onPlay() }
    stop.setOnClickListener { onStop() }
    this.kind = kind
    isVisible = true
    playNow.requestFocus()
  }

  private var kind = ""
  fun count(seconds: Int) {
    countdown.text = "$kind in $seconds"
  }

  private fun text(size: Float, color: Int) = TextView(context).apply {
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
  }

  private fun button(label: String) = text(16f, Color.WHITE).apply {
    text = label
    gravity = Gravity.CENTER
    isFocusable = true
    isClickable = true
    setPadding(dp(20), dp(10), dp(20), dp(10))
    val focused = intArrayOf(android.R.attr.state_focused)
    setTextColor(ColorStateList(arrayOf(focused, intArrayOf()), intArrayOf(0xFF14181B.toInt(), Color.WHITE)))
    background = GradientDrawable().apply {
      cornerRadius = dp(24).toFloat()
      color = ColorStateList(arrayOf(focused, intArrayOf()), intArrayOf(0xFFF2B84B.toInt(), 0xFF35414A.toInt()))
    }
  }

  private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
}
