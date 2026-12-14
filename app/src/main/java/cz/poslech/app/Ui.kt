package cz.poslech.app

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.Button
import android.widget.TextView

/**
 * Společný vzhled: velké písmo, vysoký kontrast, velká tlačítka.
 */
class Ui(private val a: Activity) {
    val p = Prefs(a)

    val bg: Int
    val fg: Int
    val accent: Int
    val buttonBg: Int
    val buttonFg: Int

    init {
        when (p.theme) {
            "white" -> { bg = Color.BLACK; fg = Color.WHITE; accent = Color.WHITE; buttonBg = Color.WHITE; buttonFg = Color.BLACK }
            "light" -> { bg = Color.WHITE; fg = Color.BLACK; accent = Color.BLACK; buttonBg = Color.BLACK; buttonFg = Color.WHITE }
            else -> { bg = Color.BLACK; fg = Color.WHITE; accent = AMBER; buttonBg = AMBER; buttonFg = Color.BLACK }
        }
    }

    fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    /** Velikost písma podle nastavení (100–200 %). */
    fun sp(base: Float) = base * p.textScale / 100f

    fun text(s: String, size: Float, color: Int = fg, bold: Boolean = false): TextView {
        val t = TextView(a)
        t.text = s
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(size))
        t.setTextColor(color)
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        t.setLineSpacing(0f, 1.1f)
        return t
    }

    /** Velké tlačítko. [speak] = popis pro čtečku obrazovky telefonu. */
    fun button(label: String, size: Float, speak: String = label, onClick: () -> Unit): Button {
        val b = Button(a)
        b.text = label
        b.isAllCaps = false
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(size))
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        b.setTextColor(buttonFg)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(6), dp(6), dp(6), dp(6))
        b.contentDescription = speak
        b.background = background(buttonBg)
        b.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
        return b
    }

    private fun background(color: Int): StateListDrawable {
        fun shape(c: Int, stroke: Int) = GradientDrawable().apply {
            setColor(c); cornerRadius = dp(14).toFloat(); setStroke(dp(3), stroke)
        }
        return StateListDrawable().apply {
            // Stisknuté tlačítko obrátí barvy, ať je vidět, že se něco stalo.
            addState(intArrayOf(android.R.attr.state_pressed), shape(bg, color))
            addState(intArrayOf(), shape(color, color))
        }
    }

    companion object {
        val AMBER = Color.parseColor("#FFB300")
    }
}
