package com.pebblefetch

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import com.pebblefetch.ui.LinkInbox
import com.pebblefetch.ui.PebbleFetchRoot

/**
 * The app's one screen host, and the launcher entry.
 *
 * A link opened from a browser, or shared from another app, lands here as an intent: it is put in
 * [LinkInbox] and the Scan page picks it up and scans it straight away.
 */
class MainActivity : ComponentActivity() {
    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* allowed or not */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        LinkInbox.offer(intent)
        setContent { PebbleFetchRoot() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        LinkInbox.offer(intent)
    }
}
