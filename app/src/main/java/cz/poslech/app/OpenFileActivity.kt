package cz.poslech.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * „Otevřít v… Poslech“: zvukový soubor ze Stažených, ze Souborů nebo
 * z přílohy se rovnou přehraje v přehrávači (a zapamatuje se pozice).
 */
class OpenFileActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri != null) {
            // Zkusit trvalé povolení (jde jen u některých zdrojů) a jinak
            // najít stejný soubor v systémovém seznamu médií.
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}
            val playable = Library.toMediaStoreUri(this, uri)
            val id = Library.URI_PREFIX + playable
            PlayerService.send(this, PlayerService.ACT_OPEN) {
                putExtra(PlayerService.EXTRA_BOOK, id)
                setDataAndType(playable, intent.type)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
