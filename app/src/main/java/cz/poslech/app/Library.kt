package cz.poslech.app

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/** Jedna kapitola = jeden zvukový soubor. */
class Chapter(val uri: Uri, val name: String, val durationMs: Long)

/** Kniha = složka se zvukovými soubory (nebo samostatný soubor). */
class Book(val id: String, val title: String, val chapters: List<Chapter>) {
    val durationMs: Long get() = chapters.sumOf { it.durationMs }

    /** Kolik milisekund je od začátku knihy na dané pozici. */
    fun elapsedMs(chapter: Int, ms: Long): Long =
        chapters.take(chapter.coerceIn(0, chapters.size)).sumOf { it.durationMs } + ms
}

/**
 * Najde audioknihy v telefonu přes systémový seznam médií (MediaStore).
 * Nic nekopíruje a nic nikam neposílá, jen čte, co v telefonu už je.
 */
object Library {

    private val EXT = setOf("mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "flac", "wav", "wma", "amr", "3gp", "mka")

    @Volatile private var cache: List<Book>? = null

    fun cached(): List<Book>? = cache

    fun find(context: Context, id: String): Book? {
        if (id.startsWith(URI_PREFIX)) return single(context, Uri.parse(id.removePrefix(URI_PREFIX)))
        if (id.startsWith(FILE_PREFIX)) {
            val uri = Prefs(context).fileUri(id) ?: return null
            return single(context, Uri.parse(uri), id)
        }
        return (cache ?: load(context)).firstOrNull { it.id == id }
    }

    /** Kniha z jednoho souboru otevřeného přes „Otevřít v…“ (id začíná „uri:“). */
    const val URI_PREFIX = "uri:"
    /** Soubor otevřený přes „Otevřít v…“, poznaný podle jména a velikosti. */
    const val FILE_PREFIX = "soubor:"
    private val singles = HashMap<String, Book>()

    fun isSingle(id: String) = id.startsWith(URI_PREFIX) || id.startsWith(FILE_PREFIX)

    /**
     * Klíč souboru podle jména a velikosti. Stejný soubor tak naváže na
     * uloženou pozici, i když ho správce souborů pošle pokaždé s jinou adresou.
     */
    fun fileKey(context: Context, uri: Uri): String {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: uri.toString()
        var size = -1L
        try {
            context.contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (_: Exception) {}
        return "$FILE_PREFIX$name|$size"
    }

    fun single(context: Context, uri: Uri, id: String = URI_PREFIX + uri): Book {
        singles[id]?.let { if (it.chapters.firstOrNull()?.uri == uri) return it }
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Zvukový soubor"
        try {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
            }
        } catch (_: Exception) {}
        var dur = 0L
        try {
            val r = android.media.MediaMetadataRetriever()
            r.setDataSource(context, uri)
            dur = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            r.release()
        } catch (_: Exception) {}
        val b = Book(id, cleanTitle(stripExt(name)), listOf(Chapter(uri, stripExt(name), dur)))
        singles[id] = b
        return b
    }

    /**
     * Soubor z „Otevřít v…“ zkusit najít v systémovém seznamu médií podle
     * jména a velikosti: k takové adrese má appka trvalé povolení, k adrese
     * od správce souborů jen dočasné.
     */
    fun toMediaStoreUri(context: Context, uri: Uri): Uri {
        if (uri.authority == MediaStore.AUTHORITY) return uri
        try {
            var name: String? = null
            var size = -1L
            context.contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                null, null, null
            )?.use { c -> if (c.moveToFirst()) { name = c.getString(0); size = if (c.isNull(1)) -1 else c.getLong(1) } }
            val n = name ?: return uri
            val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val sel = if (size >= 0) "${MediaStore.Audio.Media.DISPLAY_NAME}=? AND ${MediaStore.Audio.Media.SIZE}=?"
            else "${MediaStore.Audio.Media.DISPLAY_NAME}=?"
            val args = if (size >= 0) arrayOf(n, size.toString()) else arrayOf(n)
            context.contentResolver.query(collection, arrayOf(MediaStore.Audio.Media._ID), sel, args, null)?.use { c ->
                if (c.moveToFirst()) return ContentUris.withAppendedId(collection, c.getLong(0))
            }
        } catch (_: Exception) {}
        return uri
    }

    /** Načte knihy znovu (pomalejší; volat mimo hlavní vlákno). */
    fun load(context: Context): List<Book> {
        val p = Prefs(context)
        val chosen = p.folder
        val files = query(context).filter { inChosen(it.folder, chosen) }
        // Seskupit podle složky. Soubory přímo ve vybrané složce (nebo ve Stažených)
        // jsou každý svou knihou; podsložka = jedna kniha.
        val groups = LinkedHashMap<String, MutableList<Triple<Uri, String, Long>>>()
        for (f in files) {
            val folder = f.folder.trimEnd('/')
            val looseInRoot = folder.isEmpty() || isDownloadsRoot(folder) ||
                (chosen.isNotEmpty() && chosen != "*" && folder.equals(chosen, true))
            val key = if (looseInRoot) "$folder/${f.name}" else folder
            groups.getOrPut(key) { ArrayList() }.add(Triple(f.uri, f.name, f.durationMs))
        }
        val books = groups.map { (key, list) ->
            val sorted = list.sortedWith { a, b -> naturalCompare(a.second, b.second) }
            val title = if (list.size == 1 && key.endsWith("/" + list[0].second)) stripExt(list[0].second)
            else key.substringAfterLast('/')
            Book(key, cleanTitle(title), sorted.map { Chapter(it.first, stripExt(it.second), it.third) })
        }.sortedWith { a, b -> naturalCompare(a.title, b.title) }
        cache = books
        return books
    }

    private class FileRow(val uri: Uri, val name: String, val folder: String, val durationMs: Long)

    /**
     * Složky, ve kterých jsou nějaké zvukové soubory, s počtem souborů —
     * pro výběr v nastavení (nikdo nemusí nic hledat ve správci souborů).
     * Podsložky se sčítají do nadřazené, ať seznam není dlouhý.
     */
    fun audioFolders(context: Context): List<Pair<String, Int>> {
        val counts = HashMap<String, Int>()
        for (f in query(context)) {
            val parts = f.folder.split('/').filter { it.isNotEmpty() }
            // Ukázat 1. a 2. úroveň (např. „Music“ i „Music/Audioknihy“).
            for (depth in 1..minOf(2, parts.size)) {
                val key = parts.take(depth).joinToString("/")
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return counts.entries.sortedWith { a, b -> naturalCompare(a.key, b.key) }.map { it.key to it.value }
    }

    private fun inChosen(folder: String, chosen: String): Boolean = when (chosen) {
        "" -> isDownloads(folder)
        "*" -> true
        else -> folder.equals(chosen, true) || folder.startsWith("$chosen/", true)
    }

    private fun isDownloadsRoot(folder: String) =
        folder.equals("Download", true) || folder.equals("Downloads", true)

    private fun query(context: Context): List<FileRow> {
        val out = ArrayList<FileRow>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val useRelative = Build.VERSION.SDK_INT >= 29
        val pathCol = if (useRelative) MediaStore.Audio.Media.RELATIVE_PATH else MediaStore.Audio.Media.DATA
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            pathCol,
        )
        // Vyzvánění, budíky a zvuky oznámení nejsou knihy.
        val selection = "${MediaStore.Audio.Media.IS_RINGTONE}=0 AND ${MediaStore.Audio.Media.IS_ALARM}=0 AND " +
            "${MediaStore.Audio.Media.IS_NOTIFICATION}=0"
        try {
            context.contentResolver.query(collection, projection, selection, null, null)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val iPath = c.getColumnIndexOrThrow(pathCol)
                while (c.moveToNext()) {
                    val name = c.getString(iName) ?: continue
                    if (name.substringAfterLast('.', "").lowercase() !in EXT) continue
                    var folder = c.getString(iPath) ?: continue
                    if (!useRelative) {
                        // Stará cesta: /storage/emulated/0/Download/Kniha/01.mp3 → Download/Kniha
                        folder = folder.substringBeforeLast('/')
                        val idx = folder.indexOf("/0/")
                        folder = if (idx >= 0) folder.substring(idx + 3) else folder.substringAfter("/storage/").substringAfter('/')
                    }
                    folder = folder.trimEnd('/')
                    val uri = ContentUris.withAppendedId(collection, c.getLong(iId))
                    out.add(FileRow(uri, name, folder, c.getLong(iDur)))
                }
            }
        } catch (_: SecurityException) {
            // Bez povolení „Hudba a zvuk“ nic nenajdeme; LibraryActivity o něj požádá.
        }
        return out
    }

    private fun isDownloads(folder: String): Boolean {
        val top = folder.substringBefore('/')
        return top.equals("Download", true) || top.equals("Downloads", true)
    }

    private fun stripExt(n: String) = n.substringBeforeLast('.', n)

    private fun cleanTitle(t: String) = t.replace('_', ' ').trim()

    /** Řadí „2“ před „10“ (kapitola 2 je před kapitolou 10). */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val cmp = na.compareTo(nb)
                if (cmp != 0) return cmp
                i = ei; j = ej
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++; j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    fun formatTime(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    /** „2 hodiny 5 minut“ — pro hlasové hlášení a popisky. */
    fun spokenDuration(ms: Long): String {
        val totalMin = (ms / 60000).toInt()
        val h = totalMin / 60
        val m = totalMin % 60
        val parts = ArrayList<String>()
        if (h > 0) parts.add("$h " + when (h) { 1 -> "hodina"; in 2..4 -> "hodiny"; else -> "hodin" })
        if (m > 0 || h == 0) parts.add("$m " + when (m) { 1 -> "minuta"; in 2..4 -> "minuty"; else -> "minut" })
        return parts.joinToString(" ")
    }
}
