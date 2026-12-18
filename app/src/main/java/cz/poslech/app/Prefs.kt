package cz.poslech.app

import android.content.Context
import android.content.SharedPreferences

/** Nastavení appky a uložené pozice v knihách. */
class Prefs(context: Context) {
    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("nastaveni", Context.MODE_PRIVATE)
    private val pos: SharedPreferences =
        context.applicationContext.getSharedPreferences("pozice", Context.MODE_PRIVATE)

    private fun b(k: String) = sp.getBoolean(k, DEF_BOOL[k] ?: false)
    private fun i(k: String) = sp.getInt(k, DEF_INT[k] ?: 0)
    private fun s(k: String) = sp.getString(k, DEF_STR[k]) ?: DEF_STR[k].orEmpty()

    /** Rychlost v procentech (100 = normální). */
    val speed get() = i(K_SPEED)
    val skipSec get() = i(K_SKIP)
    val rewindSec get() = i(K_REWIND)
    val theme get() = s(K_THEME)
    val textScale get() = i(K_TEXT_SCALE)
    /** Kde hledat knihy: "" = Stažené soubory, "*" = celý telefon, jinak cesta složky. */
    val folder get() = s(K_FOLDER)
    val headsetChapters get() = b(K_HEADSET_CHAPTERS)
    val sleepFade get() = b(K_SLEEP_FADE)
    val sleepMinutes get() = i(K_SLEEP_LAST)

    var lastBook: String
        get() = pos.getString("posledni", "") ?: ""
        set(v) = pos.edit().putString("posledni", v).apply()

    /** Uložená pozice v knize: kapitola, milisekundy, kdy se uložilo. */
    data class Place(val chapter: Int, val ms: Long, val savedAt: Long)

    fun place(bookId: String): Place? {
        val raw = pos.getString("k:$bookId", null) ?: return null
        val p = raw.split(':')
        if (p.size < 3) return null
        return Place(p[0].toIntOrNull() ?: 0, p[1].toLongOrNull() ?: 0L, p[2].toLongOrNull() ?: 0L)
    }

    fun savePlace(bookId: String, chapter: Int, ms: Long) {
        pos.edit().putString("k:$bookId", "$chapter:$ms:${System.currentTimeMillis()}").apply()
    }

    /** Adresa souboru otevřeného přes „Otevřít v…“ (podle jeho klíče). */
    fun fileUri(key: String): String? = pos.getString("uri:$key", null)

    /**
     * Zapamatovat soubor otevřený přes „Otevřít v…“. Drží se posledních
     * [MAX_FILES] souborů; u starších se zapomene i pozice.
     */
    fun rememberFile(key: String, uri: String) {
        val list = (pos.getString("soubory", "") ?: "").split('\n').filter { it.isNotEmpty() && it != key }.toMutableList()
        list.add(0, key)
        val e = pos.edit().putString("uri:$key", uri)
        while (list.size > MAX_FILES) {
            val old = list.removeAt(list.size - 1)
            e.remove("uri:$old").remove("k:$old").remove("hotovo:$old")
        }
        e.putString("soubory", list.joinToString("\n")).apply()
    }

    /** Kdy se v knize naposledy poslouchalo (pro řazení knihovny). */
    fun lastListened(bookId: String): Long = place(bookId)?.savedAt ?: 0L

    fun markFinished(bookId: String, finished: Boolean) {
        pos.edit().putBoolean("hotovo:$bookId", finished).apply()
    }

    fun isFinished(bookId: String) = pos.getBoolean("hotovo:$bookId", false)

    companion object {
        const val MAX_FILES = 30
        const val K_SPEED = "speed"
        const val K_SKIP = "skip"
        const val K_REWIND = "rewind"
        const val K_THEME = "theme"
        const val K_TEXT_SCALE = "text_scale"
        const val K_FOLDER = "folder"
        const val K_HEADSET_CHAPTERS = "headset_chapters"
        const val K_SLEEP_FADE = "sleep_fade"
        const val K_SLEEP_LAST = "sleep_last"

        val DEF_BOOL = mapOf(
            K_HEADSET_CHAPTERS to false,
            K_SLEEP_FADE to true,
        )
        val DEF_INT = mapOf(
            K_SPEED to 100,
            K_SKIP to 30,
            K_REWIND to 10,
            K_TEXT_SCALE to 100,
            K_SLEEP_LAST to 30,
        )
        val DEF_STR = mapOf(
            K_THEME to "yellow",
            K_FOLDER to "",
        )
    }
}
