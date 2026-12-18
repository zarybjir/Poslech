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
 * Úvodní obrazovka: rovnou seznam knih (naposledy poslouchané nahoře)
 * a nahoře velký pruh „Pokračovat“. Klepnutí knihu spustí a otevře přehrávač.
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
        themeShown = ui.p.theme
        scaleShown = ui.p.textScale
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ui.bg)
            setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10))
        }
        resume = ui.button("", 24f, "Pokračovat") { openPlayer(ui.p.lastBook) }
        resume.maxLines = 3
        root.addView(resume, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(110)))
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(ui.button("↻ Hledat znovu", 20f, "Znovu najít knihy") { reload() },
            LinearLayout.LayoutParams(0, ui.dp(64), 1f))
        top.addView(ui.button("⚙ Nastavení", 20f, "Nastavení") {
            startActivity(android.content.Intent(this, SettingsActivity::class.java))
        }, LinearLayout.LayoutParams(0, ui.dp(64), 1f).apply { leftMargin = ui.dp(6) })
        root.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = ui.dp(6)
        })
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
        list.setOnItemClickListener { _, _, i, _ -> openPlayer(books[i].id) }
        if (hasPermission()) {
            val cached = Library.cached()
            if (cached != null) { folderShown = ui.p.folder; show(cached) } else reload()
        } else askPermission()
    }

    override fun onResume() {
        super.onResume()
        // Nastavení (složka, barvy, písmo) se mohla změnit.
        if (ui.p.folder != folderShown && hasPermission()) reload()
        if (ui.p.theme != themeShown || ui.p.textScale != scaleShown) recreate()
        showResume()
        adapter.notifyDataSetChanged()
    }

    private var folderShown: String? = null
    private lateinit var themeShown: String
    private var scaleShown = 0
    private lateinit var resume: android.widget.Button

    /** Tlačítko Zpět na úvodní obrazovce appku zavře — a s ní i přehrávání. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (PlayerService.instance != null) PlayerService.send(this, PlayerService.ACT_STOP)
        finishAndRemoveTask()
    }

    /** Spustí knihu a otevře přehrávač. */
    private fun openPlayer(id: String) {
        if (id.isEmpty()) return
        PlayerService.send(this, PlayerService.ACT_OPEN) { putExtra(PlayerService.EXTRA_BOOK, id) }
        startActivity(android.content.Intent(this, MainActivity::class.java))
    }

    private fun showResume() {
        val id = ui.p.lastBook
        val last = if (id.startsWith(Library.URI_PREFIX)) PlayerService.instance?.book?.takeIf { it.id == id }
        else Library.cached()?.firstOrNull { it.id == id }
        if (last == null) {
            resume.visibility = View.GONE
            return
        }
        resume.visibility = View.VISIBLE
        val playing = PlayerService.instance?.let { it.book?.id == last.id && it.isPlaying } == true
        resume.text = (if (playing) "🔊 Hraje: " else "▶ Pokračovat: ") + last.title
        resume.contentDescription = (if (playing) "Hraje " else "Pokračovat v knize ") + last.title
    }

    private fun hasPermission(): Boolean {
        val perm = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO
        else android.Manifest.permission.READ_EXTERNAL_STORAGE
        return checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun askPermission() {
        val need = ArrayList<String>()
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            need.add(android.Manifest.permission.READ_MEDIA_AUDIO)
            need.add(android.Manifest.permission.POST_NOTIFICATIONS)
        } else need.add(android.Manifest.permission.READ_EXTERNAL_STORAGE)
        info.text = "Appka potřebuje povolení k hudbě a zvuku, jinak knihy nenajde. Potvrď ho, prosím."
        requestPermissions(need.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        reload()
    }


    private fun reload() {
        folderShown = ui.p.folder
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
        val where = when (ui.p.folder) { "" -> "ve Stažených souborech"; "*" -> "v telefonu"; else -> "ve složce ${ui.p.folder}" }
        info.text = if (books.isEmpty()) {
            "Žádné knihy jsem $where nenašel.\n\nV ⚙ Nastavení → Složka s knihami vyber, kde knihy jsou. " +
                "Pokud appka nemá povolení „Hudba a zvuk“, povol ho v nastavení telefonu."
        } else "Knihy $where: ${books.size}. Klepni na knihu a začne hrát."
        adapter.notifyDataSetChanged()
        showResume()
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
