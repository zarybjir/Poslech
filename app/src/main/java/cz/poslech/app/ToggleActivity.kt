package cz.poslech.app

import android.app.Activity
import android.os.Bundle

/**
 * Neviditelná „aplikace“ pro boční tlačítko XCover (nebo ikonu na ploše):
 * přepne Hrát/Pauza a hned se zavře. Tchán tak nemusí na displej.
 */
class ToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayerService.send(this, PlayerService.ACT_TOGGLE)
        finish()
    }
}
