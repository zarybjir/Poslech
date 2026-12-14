package cz.poslech.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * Seznam knih: naposledy poslouchané nahoře, velké řádky.
 * Klepnutí knihu spustí a vrátí se do přehrávače.
 */
class LibraryActivity : Activity() {

    private lateinit var ui: Ui
    private lateinit var list: ListView
    private lateinit var info: TextView
    private var books: List<Book> = emptyList()
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bg)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(ui.button("◀ Zpět", 22f, "Zpět k přehrávači") { finish() },
            LinearLayout.LayoutParams(0, ui.dp(72), 1f))
        top.addView(ui.button("↻ Hledat znovu", 20f, "Znovu najít knihy") { reload() },
            LinearLayout.LayoutParams(0, ui.dp(72), 1f).apply { leftMargin = ui.dp(6) })
        root.addView(top)
        info = ui.text("Hledám knihy…", 20f).apply { setPadding(0, ui.dp(8), 0, ui.dp(8)) }
        root.addView(info)
        list = ListView(this).apply {
            divider = null
            dividerHeight = ui.dp(8)
            setBackgroundColor(ui.bg)
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ ->
            val b = books[i]
            PlayerService.send(this, PlayerService.ACT_OPEN) { putExtra(PlayerService.EXTRA_BOOK, b.id) }
            finish()
        }
        list.setOnItemLongClickListener { _, _, i, _ ->
            if (ui.p.speakButtons) ui.say(describe(books[i]))
            true
        }
        val cached = Library.cached()
        if (cached != null) show(cached) else reload()
    }

    override fun onDestroy() {
        ui.release()
        super.onDestroy()
    }

    private fun reload() {
        info.text = "Hledám knihy…"
        Thread {
            val b = Library.load(this)
            main.post { show(b) }
        }.start()
    }

    private fun show(all: List<Book>) {
        // Naposledy poslouchané nahoře, pak podle abecedy.
        books = all.sortedWith(
            compareByDescending<Book> { ui.p.lastListened(it.id) }
                .thenComparator { a, b -> Library.naturalCompare(a.title, b.title) }
        )
        info.text = if (books.isEmpty()) {
            "Žádné knihy jsem nenašel.\n\nDej knihy do složky Stažené soubory (Download), " +
                "každou knihu do vlastní složky. Pak klepni na ↻ Hledat znovu.\n\n" +
                "Pokud appka nemá povolení „Hudba a zvuk“, povol ho v nastavení telefonu."
        } else "Knih: ${books.size}. Klepni na knihu a začne hrát."
        adapter.notifyDataSetChanged()
    }

    private fun progressText(b: Book): String {
        if (ui.p.isFinished(b.id)) return "dohráno"
        val place = ui.p.place(b.id) ?: return "nová"
        val total = b.durationMs
        if (total <= 0) return "rozposlechnuto"
        val pct = (b.elapsedMs(place.chapter, place.ms) * 100 / total).toInt()
        return "rozposlechnuto $pct %"
    }

    private fun describe(b: Book): String {
        val chapters = b.chapters.size
        val ch = when (chapters) { 1 -> "1 kapitola"; in 2..4 -> "$chapters kapitoly"; else -> "$chapters kapitol" }
        return "${b.title}. $ch, ${Library.spokenDuration(b.durationMs)}, ${progressText(b)}."
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = books.size
        override fun getItem(i: Int) = books[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, convertView: View?, parent: ViewGroup?): View {
            val b = books[i]
            val row = LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (b.id == ui.p.lastBook) Color.parseColor("#332600") else ui.bg)
                    setStroke(ui.dp(3), ui.accent)
                    cornerRadius = ui.dp(12).toFloat()
                }
            }
            row.addView(ui.text(b.title, 24f, ui.accent, bold = true).apply { maxLines = 3 })
            val chapters = b.chapters.size
            val ch = when (chapters) { 1 -> "1 kapitola"; in 2..4 -> "$chapters kapitoly"; else -> "$chapters kapitol" }
            row.addView(ui.text("$ch · ${Library.spokenDuration(b.durationMs)}", 18f))
            row.addView(ui.text(progressText(b), 18f, bold = true))
            row.contentDescription = describe(b)
            return row
        }
    }
}
