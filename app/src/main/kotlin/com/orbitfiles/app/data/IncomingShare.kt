package com.orbitfiles.app.data

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** Content another app sent to us through the Android share sheet. */
data class IncomingShare(
    val uris: List<Uri>,
    /** Plain text shared without any file (saved as a .txt). */
    val text: String?,
    val subject: String?,
) {
    companion object {
        fun from(intent: Intent?): IncomingShare? {
            if (intent == null) return null
            val action = intent.action
            if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
            val uris = LinkedHashSet<Uri>()
            if (action == Intent.ACTION_SEND) {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
            } else {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
            }
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
            }
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
            if (uris.isEmpty() && text == null) return null
            return IncomingShare(uris.toList(), if (uris.isEmpty()) text else null, subject)
        }
    }
}
