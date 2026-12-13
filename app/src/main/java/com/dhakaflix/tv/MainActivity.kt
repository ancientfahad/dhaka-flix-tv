package com.dhakaflix.tv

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

        val repo = DhakaFlixRepository(applicationContext)

        setContent {
            var session by remember { mutableStateOf<ActivePlaybackSession?>(null) }

            val active = session
            if (active != null) {
                PlaybackScreen(
                    initialVideo = active.video,
                    playlist = active.playlist,
                    initialIndex = active.index,
                    externalSubs = active.subs,
                    repo = repo,
                    onClose = { session = null }
                )
            } else {
                BrowseScreen(
                    repo = repo,
                    onPlayVideo = { vid, list, idx, subs ->
                        session = ActivePlaybackSession(vid, list, idx, subs)
                    }
                )
            }
        }
    }
}
