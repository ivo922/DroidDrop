package dev.ivo.droiddrop

import androidx.activity.ComponentActivity

/**
 * "Send clipboard" from the notification and the Quick Settings tile. It has no layout. Android lets an app read the
 * clipboard only while it has window focus, so the read waits for onWindowFocusChanged(true).
 */
class SendClipboardActivity : ComponentActivity() {
    private var handled = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true
        val snapshot = OutgoingClip.read(this)
        OutgoingClip.send(this, snapshot, automatic = false, onReadDone = ::finish)
    }
}
