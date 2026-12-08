package com.remotelocker.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.remotelocker.app.ui.RemoteLockerScreen
import com.remotelocker.app.ui.RemoteLockerViewModel
import com.remotelocker.app.ui.theme.ObsidianBg
import com.remotelocker.app.ui.theme.RemoteLockerTheme

class MainActivity : FragmentActivity() {
    private val viewModel: RemoteLockerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        enableEdgeToEdge()
        setContent {
            RemoteLockerTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = ObsidianBg) {
                    RemoteLockerScreen(
                        activity = this,
                        viewModel = viewModel
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val data = intent?.dataString ?: return
        if (data.startsWith("remotelocker://pair", ignoreCase = true)) {
            viewModel.handlePairingUri(data)
        }
    }
}
