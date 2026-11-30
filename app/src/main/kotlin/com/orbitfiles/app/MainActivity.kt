package com.orbitfiles.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import com.orbitfiles.app.data.IncomingShare
import com.orbitfiles.app.ui.OrbitRoot

/**
 * Single activity. Extends FragmentActivity (a ComponentActivity) because BiometricPrompt
 * needs it; the whole UI is Jetpack Compose.
 */
class MainActivity : FragmentActivity() {
    /** Deep link from launcher shortcuts ("search", "cleaner", "vault", "share"). */
    val pendingDestination = mutableStateOf<String?>(null)

    /** Files/text received from another app via the share sheet, waiting to be saved. */
    val pendingShare = mutableStateOf<IncomingShare?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Don't replay an old share when restored or reopened from Recents.
        val fromHistory = ((intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (savedInstanceState == null && !fromHistory) handleIntent(intent)
        val container = (application as OrbitApplication).container
        setContent { OrbitRoot(container, this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra("destination")?.let { pendingDestination.value = it }
        IncomingShare.from(intent)?.let { pendingShare.value = it }
    }
}
