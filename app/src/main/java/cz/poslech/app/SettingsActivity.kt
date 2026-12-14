package cz.poslech.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/** Nastavení: každá volba je velké tlačítko, které ukazuje, co je nastavené. */
class SettingsActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var box: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        build()
    }

    override fun onDestroy() {
        ui.release()
        super.onDestroy()
    }

    private fun build() {
        ui = Ui(this)
        val scroll = ScrollView(this).apply { setBackgroundColor(ui.bg) }
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(24))
        }
        scroll.addView(box)
        setContentView(scroll)

        add(ui.button("◀ Zpět", 24f, "Zpět k přehrávači") { finish() })

        choice("Rychlost přehrávání", Prefs.K_SPEED, ui.p.speed,
            listOf(75 to "Pomaleji (0,75×)", 90 to "Trochu pomaleji (0,9×)", 100 to "Normálně",
                110 to "Trochu rychleji (1,1×)", 125 to "Rychleji (1,25×)", 150 to "Hodně rychle (1,5×)"))
        choice("Posun tlačítky ⏪ ⏩", Prefs.K_SKIP, ui.p.skipSec,
            listOf(10 to "10 sekund", 15 to "15 sekund", 30 to "30 sekund", 60 to "1 minuta"))
        choice("Po pauze se vrátit", Prefs.K_REWIND, ui.p.rewindSec,
            listOf(0 to "Nevracet", 5 to "o 5 sekund", 10 to "o 10 sekund", 30 to "o 30 sekund"))
        toggle("Hlasová hlášení", Prefs.K_ANNOUNCE, ui.p.announce,
            "Řekne název knihy, kapitolu, „Pauza“, časovač…")
        toggle("Podržením tlačítka přečíst jeho název", Prefs.K_SPEAK_BUTTONS, ui.p.speakButtons, "")
        toggle("Tlačítka ⏮ ⏭ na sluchátkách mění kapitolu", Prefs.K_HEADSET_CHAPTERS, ui.p.headsetChapters,
            "Jinak posouvají o kus zpět a vpřed.")
        toggle("Před vypnutím pomalu ztišit", Prefs.K_SLEEP_FADE, ui.p.sleepFade, "")
        choiceStr("Barvy", Prefs.K_THEME, ui.p.theme,
            listOf("yellow" to "Žlutá na černé", "white" to "Bílá na černé", "light" to "Černá na bílé"), rebuild = true)
        choice("Velikost písma", Prefs.K_TEXT_SCALE, ui.p.textScale,
            listOf(100 to "Normální", 120 to "Větší", 140 to "Velké", 160 to "Hodně velké"), rebuild = true)
        folderButton()

        add(ui.text(
            "Tip: na boční tlačítko XCover si v nastavení telefonu (Pokročilé funkce → Tlačítko XCover) " +
                "nastav aplikaci „Poslech – Hrát/Pauza“. Pak jde knihu spustit a zastavit bez dívání.",
            18f
        ).apply { setPadding(0, ui.dp(16), 0, 0) })
    }

    /** Výběr složky s knihami ze seznamu složek, kde jsou zvukové soubory. */
    private fun folderButton() {
        val cur = when (ui.p.folder) { "" -> "Stažené soubory"; "*" -> "Celý telefon"; else -> ui.p.folder }
        val b = ui.button("Složka s knihami:\n▸ $cur", 22f, "Složka s knihami: $cur") {
            Thread {
                val folders = Library.audioFolders(this)
                runOnUiThread {
                    val opts = ArrayList<Pair<String, String>>()
                    opts.add("" to "Stažené soubory (Download)")
                    opts.add("*" to "Celý telefon")
                    for ((f, n) in folders) {
                        if (f.equals("Download", true)) continue
                        opts.add(f to "$f  ($n souborů)")
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Kde jsou knihy?")
                        .setItems(opts.map { it.second }.toTypedArray()) { _, i ->
                            ui.p.sp.edit().putString(Prefs.K_FOLDER, opts[i].first).apply()
                            if (ui.p.speakButtons) ui.say(opts[i].second.substringBefore("  ("))
                            Thread { Library.load(this) }.start()
                            ui.release()
                            build()
                        }
                        .setNegativeButton("Zpět", null)
                        .show()
                }
            }.start()
        }
        b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        add(b)
        add(ui.text("Každá podsložka je jedna kniha, soubory v ní jsou kapitoly.", 16f))
    }

    private fun add(v: android.view.View, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT) {
        box.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply {
            topMargin = ui.dp(8)
        })
    }

    private fun toggle(label: String, key: String, value: Boolean, help: String, after: () -> Unit = {}) {
        fun text(v: Boolean) = "$label:\n${if (v) "✔ ZAPNUTO" else "✘ VYPNUTO"}"
        var cur = value
        lateinit var b: android.widget.Button
        b = ui.button(text(cur), 22f, "$label, ${if (cur) "zapnuto" else "vypnuto"}") {
            cur = !cur
            ui.p.sp.edit().putBoolean(key, cur).apply()
            b.text = text(cur)
            b.contentDescription = "$label, ${if (cur) "zapnuto" else "vypnuto"}"
            if (ui.p.speakButtons) ui.say(if (cur) "Zapnuto" else "Vypnuto")
            after()
        }
        b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        add(b)
        if (help.isNotEmpty()) add(ui.text(help, 16f))
    }

    private fun choice(label: String, key: String, value: Int, options: List<Pair<Int, String>>, rebuild: Boolean = false) =
        pick(label, value.toString(), options.map { it.first.toString() to it.second }, rebuild) {
            ui.p.sp.edit().putInt(key, it.toInt()).apply()
            if (key == Prefs.K_SPEED) PlayerService.instance?.applySettingsNow()
        }

    private fun choiceStr(label: String, key: String, value: String, options: List<Pair<String, String>>, rebuild: Boolean = false) =
        pick(label, value, options, rebuild) { ui.p.sp.edit().putString(key, it).apply() }

    private fun pick(label: String, value: String, options: List<Pair<String, String>>, rebuild: Boolean, save: (String) -> Unit) {
        val current = options.firstOrNull { it.first == value }?.second ?: options.first().second
        val b = ui.button("$label:\n▸ $current", 22f, "$label: $current") {
            AlertDialog.Builder(this)
                .setTitle(label)
                .setItems(options.map { it.second }.toTypedArray()) { _, i ->
                    save(options[i].first)
                    if (ui.p.speakButtons) ui.say(options[i].second)
                    ui.release()
                    build() // překreslit s novou hodnotou (a případně novými barvami)
                }
                .setNegativeButton("Zpět", null)
                .show()
        }
        b.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        add(b)
        if (rebuild) Unit
    }
}
