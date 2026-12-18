package cz.poslech.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * „Otevřít v… Poslech“: zvukový soubor ze Stažených, ze Souborů nebo
 * z přílohy se přehraje v jednoduchém přehrávači a naváže na místo,
 * kde se naposledy skončilo.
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
            val key = Library.fileKey(this, uri)
            val playable = Library.toMediaStoreUri(this, uri)
            Prefs(this).rememberFile(key, playable.toString())
            PlayerService.send(this, PlayerService.ACT_OPEN) {
                putExtra(PlayerService.EXTRA_BOOK, key)
                setDataAndType(playable, intent.type)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(
                Intent(this, QuickPlayerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        }
        finish()
    }
}
