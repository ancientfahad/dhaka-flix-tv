package com.dhakaflix.tv

import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*

data class ActivePlaybackSession(
    val video: MediaEntry,
    val playlist: List<MediaEntry>,
    val index: Int,
    val subs: List<SubtitleFile>
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        val isTelevision = uiModeManager.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

        val repo = DhakaFlixRepository(applicationContext)

        setContent {
            var showSplash by remember { mutableStateOf(true) }
            var session by remember { mutableStateOf<ActivePlaybackSession?>(null) }

            LaunchedEffect(session, isTelevision) {
                requestedOrientation = if (isTelevision || session != null) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }

            if (showSplash) {
                SplashOverlay(onFinished = { showSplash = false })
            } else {
                val active = session
                if (active != null) {
                    PlaybackScreen(
                        initialVideo = active.video,
                        playlist = active.playlist,
                        initialIndex = active.index,
                        externalSubs = active.subs,
                        isTelevision = isTelevision,
                        repo = repo,
                        onClose = { session = null }
                    )
                } else {
                    BrowseScreen(
                        repo = repo,
                        isTelevision = isTelevision,
                        onPlayVideo = { vid, list, idx, subs ->
                            session = ActivePlaybackSession(vid, list, idx, subs)
                        }
                    )
                }
            }
        }
    }
}
