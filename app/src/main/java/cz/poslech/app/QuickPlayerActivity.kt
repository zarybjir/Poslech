package cz.poslech.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/**
 * Jednoduchý přehrávač pro soubor otevřený přes „Otevřít v… Poslech“:
 * jen HRÁT/STOP a posuvník po stopě. Zpět = konec přehrávání.
 */
class QuickPlayerActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var title: TextView
    private lateinit var time: TextView
    private lateinit var play: Button
    private lateinit var bar: SeekBar
    private var dragging = false
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bg)
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }
        title = ui.text("", 26f, ui.accent, bold = true).apply { maxLines = 3 }
        time = ui.text("", 34f, bold = true).apply { gravity = Gravity.CENTER }
        root.addView(title)
        root.addView(time, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ui.dp(12)
        })

        bar = SeekBar(this).apply {
            progressDrawable = thickTrack()
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ui.fg)
                setStroke(ui.dp(4), ui.accent)
                setSize(ui.dp(44), ui.dp(44))
            }
            setPadding(ui.dp(26), 0, ui.dp(26), 0)
            max = 1000
            contentDescription = "Posun ve stopě"
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) showTime(progressToMs(progress))
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                dragging = false
                PlayerService.instance?.seekTo(progressToMs(bar.progress))
            }
        })
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(90)).apply {
            topMargin = ui.dp(16)
        })

        play = ui.button("▶  HRÁT", 44f, "Hrát") { PlayerService.send(this, PlayerService.ACT_TOGGLE) }
        root.addView(play, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = ui.dp(16)
        })
        setContentView(root)
    }

    /** Tlustá dráha posuvníku: na poškrábaném malém displeji musí být vidět. */
    private fun thickTrack(): LayerDrawable {
        val back = GradientDrawable().apply {
            setColor(Color.parseColor("#444444")); cornerRadius = ui.dp(10).toFloat()
        }
        val front = ClipDrawable(GradientDrawable().apply {
            setColor(ui.accent); cornerRadius = ui.dp(10).toFloat()
        }, Gravity.START, ClipDrawable.HORIZONTAL)
        return LayerDrawable(arrayOf(back, front)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    override fun onResume() {
        super.onResume()
        PlayerService.listener = { main.post { refresh() } }
        main.post(tick)
    }

    override fun onPause() {
        super.onPause()
        PlayerService.listener = null
        main.removeCallbacks(tick)
    }

    /** Zpět = konec: přehrávání se zastaví a obrazovka zavře. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (PlayerService.instance != null) PlayerService.send(this, PlayerService.ACT_STOP)
        finishAndRemoveTask()
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, 500)
        }
    }

    private fun duration(): Long = PlayerService.instance?.chapterDurationMs ?: 0L

    private fun progressToMs(p: Int): Long = duration() * p / 1000

    private fun showTime(pos: Long) {
        time.text = "${Library.formatTime(pos)} / ${Library.formatTime(duration())}"
    }

    private fun refresh() {
        val s = PlayerService.instance
        val b = s?.book
        title.text = b?.title ?: "Načítám…"
        val err = s?.lastError
        if (err != null) title.text = "⚠ $err"
        val dur = duration()
        val pos = s?.positionMs ?: 0L
        if (!dragging) {
            showTime(pos)
            bar.progress = if (dur > 0) (pos * 1000 / dur).toInt() else 0
        }
        val playing = s?.isPlaying == true || s?.preparing == true
        play.text = if (playing) "■  STOP" else "▶  HRÁT"
        play.contentDescription = if (playing) "Stop" else "Hrát"
    }
}
