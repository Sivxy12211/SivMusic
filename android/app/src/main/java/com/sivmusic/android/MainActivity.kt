package com.sivmusic.android

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sivmusic.android.ui.theme.SivTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val pendingDeepLink = MutableStateFlow<DeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingDeepLink.value = parseDeepLink(intent)
        val app = application as SivApp
        setContent {
            val settings by app.container.settings.state.collectAsStateWithLifecycle()
            val deepLinks by pendingDeepLink.collectAsState()
            SivTheme(
                themeMode = settings.themeMode,
                accent = settings.accent,
                dynamicColor = settings.dynamicColor,
                reducedMotion = settings.reducedMotion,
            ) {
                SivAppRoot(
                    deepLinks = pendingDeepLink,
                    onDeepLinkConsumed = { pendingDeepLink.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseDeepLink(intent)?.let { pendingDeepLink.value = it }
    }

    private fun parseDeepLink(intent: Intent?): DeepLink? {
        if (intent == null) return null
        if (intent.action == "android.media.action.MEDIA_PLAY_FROM_SEARCH") {
            val query = intent.getStringExtra(SearchManager.QUERY)?.trim().orEmpty()
            return query.takeIf { it.isNotEmpty() }?.let { DeepLink.Search(it) }
        }
        if (intent.action != Intent.ACTION_VIEW) return null
        val data: Uri = intent.data ?: return null
        val videoId = data.getQueryParameter("v")?.trim()?.takeIf { it.isNotEmpty() }
        if (videoId != null) return DeepLink.PlayVideo(videoId)
        val list = data.getQueryParameter("list")?.trim()?.takeIf { it.isNotEmpty() }
        if (list != null) {
            val browseId = if (list.startsWith("VL")) list else "VL$list"
            return DeepLink.OpenPlaylist(browseId)
        }
        if (data.host.equals("youtu.be", ignoreCase = true)) {
            val segment = data.pathSegments.firstOrNull { it.isNotBlank() }
            if (!segment.isNullOrBlank()) return DeepLink.PlayVideo(segment)
        }
        return null
    }
}
