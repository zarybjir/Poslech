package cz.poslech.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Hlavní obrazovka = přehrávač. Navržená pro malý displej (720 × 1280):
 * všechno se vejde bez posouvání, tlačítko Hrát/Pauza je obří.
 */
class MainActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var title: TextView
    private lateinit var chapterText: TextView
    private lateinit var timeText: TextView
    private lateinit var bookText: TextView
    private lateinit var sleepText: TextView
    private lateinit var playBtn: android.widget.Button
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build()
        askPermissions()
    }

    override fun onResume() {
        super.onResume()
        // Nastavení (barvy, písmo) se mohla změnit — postavit obrazovku znovu.
        if (ui.p.theme != themeBuilt || ui.p.textScale != scaleBuilt) { ui.release(); build() }
        PlayerService.listener = { main.post { refresh() } }
        main.post(tick)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        PlayerService.listener = null
        main.removeCallbacks(tick)
    }

    override fun onDestroy() {
        ui.release()
        super.onDestroy()
    }

    private var themeBuilt = ""
    private var scaleBuilt = 0

    private fun build() {
        ui = Ui(this)
        themeBuilt = ui.p.theme
        scaleBuilt = ui.p.textScale
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bg)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10))
        }
        title = ui.text("", 26f, ui.accent, bold = true).apply { maxLines = 2 }
        chapterText = ui.text("", 22f)
        timeText = ui.text("", 30f, bold = true)
        bookText = ui.text("", 18f)
        sleepText = ui.text("", 18f, ui.accent).apply { visibility = View.GONE }
        root.addView(title)
        root.addView(chapterText)
        root.addView(timeText)
        root.addView(bookText)
        root.addView(sleepText)

        val skip = ui.p.skipSec
        playBtn = ui.button("▶  HRÁT", 40f, "Hrát") { PlayerService.send(this, PlayerService.ACT_TOGGLE) }
        root.addView(playBtn, weighted(4f, top = 8))

        root.addView(row(
            ui.button("⏪ $skip s", 26f, "Zpět o $skip sekund") { PlayerService.send(this, PlayerService.ACT_BACK) },
            ui.button("$skip s ⏩", 26f, "Vpřed o $skip sekund") { PlayerService.send(this, PlayerService.ACT_FWD) },
        ), weighted(1.6f))
        root.addView(row(
            ui.button("⏮ Kapitola", 22f, "Předchozí kapitola") { PlayerService.send(this, PlayerService.ACT_PREV) },
            ui.button("Kapitola ⏭", 22f, "Další kapitola") { PlayerService.send(this, PlayerService.ACT_NEXT) },
        ), weighted(1.4f))
        root.addView(row(
            ui.button("📚 Knihy", 22f, "Seznam knih") { startActivity(Intent(this, LibraryActivity::class.java)) },
            ui.button("🌙 Spánek", 22f, "Časovač vypnutí") { sleepDialog() },
            ui.button("⚙", 26f, "Nastavení") { startActivity(Intent(this, SettingsActivity::class.java)) },
        ), weighted(1.4f))
        setContentView(root)
    }

    private fun weighted(w: Float, top: Int = 6) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, w).apply { topMargin = ui.dp(top) }

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, v) in views.withIndex()) {
            val w = if (views.size == 3 && i == 2) 0.6f else 1f
            r.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w).apply {
                if (i > 0) leftMargin = ui.dp(6)
            })
        }
        return r
    }

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, 1000)
        }
    }

    private fun refresh() {
        val s = PlayerService.instance
        val book = s?.book ?: Library.cached()?.firstOrNull { it.id == ui.p.lastBook }
        if (book == null) {
            title.text = "Žádná kniha"
            chapterText.text = "Klepni na 📚 Knihy a vyber, co chceš poslouchat."
            timeText.text = ""
            bookText.text = ""
            playBtn.text = "▶  HRÁT"
            playBtn.contentDescription = "Hrát"
            sleepText.visibility = View.GONE
            return
        }
        val place = ui.p.place(book.id)
        val ch = if (s?.book?.id == book.id) s.chapter else place?.chapter ?: 0
        val pos = if (s?.book?.id == book.id) s.positionMs else place?.ms ?: 0L
        val dur = if (s?.book?.id == book.id) s.chapterDurationMs else book.chapters.getOrNull(ch)?.durationMs ?: 0L
        title.text = book.title
        chapterText.text = "Kapitola ${ch + 1} z ${book.chapters.size}"
        timeText.text = "${Library.formatTime(pos)} / ${Library.formatTime(dur)}"
        val total = book.durationMs
        if (total > 0) {
            val left = (total - book.elapsedMs(ch, pos)).coerceAtLeast(0)
            val pct = (book.elapsedMs(ch, pos) * 100 / total).toInt()
            bookText.text = "Kniha: $pct %, zbývá ${Library.spokenDuration(left)}"
        } else bookText.text = ""

        val playing = s?.isPlaying == true || s?.preparing == true
        playBtn.text = if (playing) "❚❚  PAUZA" else "▶  HRÁT"
        playBtn.contentDescription = if (playing) "Pauza" else "Hrát"

        if (s != null && (s.sleepAt > 0 || s.sleepEndOfChapter)) {
            sleepText.visibility = View.VISIBLE
            sleepText.text = if (s.sleepEndOfChapter) "🌙 Vypnu se na konci kapitoly"
            else "🌙 Vypnu se za ${Library.spokenDuration(s.sleepAt - System.currentTimeMillis() + 59_000)}"
        } else sleepText.visibility = View.GONE
    }

    private fun sleepDialog() {
        val options = listOf(
            15 to "Za 15 minut", 30 to "Za 30 minut", 45 to "Za 45 minut", 60 to "Za hodinu",
            -1 to "Na konci kapitoly", 0 to "Nevypínat",
        )
        val list = android.widget.ListView(this)
        val dlg = AlertDialog.Builder(this).setTitle("Kdy se vypnout?").setView(list)
            .setNegativeButton("Zpět", null).create()
        list.adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = options.size
            override fun getItem(i: Int) = options[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, v: View?, parent: ViewGroup?): View {
                val t = ui.text(options[i].second, 26f, bold = true)
                t.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
                t.setTextColor(android.graphics.Color.BLACK)
                return t
            }
        }
        list.setOnItemClickListener { _, _, i, _ ->
            PlayerService.send(this, PlayerService.ACT_SLEEP) { putExtra(PlayerService.EXTRA_MINUTES, options[i].first) }
            dlg.dismiss()
        }
        dlg.show()
    }

    private fun askPermissions() {
        val need = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.READ_MEDIA_AUDIO)
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                need.add(Manifest.permission.POST_NOTIFICATIONS)
        } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)
        else loadLibrary()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        loadLibrary()
    }

    private fun loadLibrary() {
        Thread {
            Library.load(this)
            main.post { refresh() }
        }.start()
    }

    companion object {
        @Suppress("unused") private const val G = Gravity.CENTER
    }
}
