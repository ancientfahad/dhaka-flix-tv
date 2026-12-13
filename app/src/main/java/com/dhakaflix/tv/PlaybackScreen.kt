package com.dhakaflix.tv

import android.graphics.Typeface
import android.net.Uri
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

data class TrackOption(val label: String, val groupIndex: Int, val trackIndex: Int)

@OptIn(UnstableApi::class, ExperimentalTvMaterial3Api::class)
@Composable
fun PlaybackScreen(
    initialVideo: MediaEntry,
    playlist: List<MediaEntry>,
    initialIndex: Int,
    externalSubs: List<SubtitleFile>,
    repo: DhakaFlixRepository,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val stageFocus = remember { FocusRequester() }

    var currentIdx by remember { mutableIntStateOf(initialIndex) }
    var activeEntry by remember { mutableStateOf(initialVideo) }
    var activeSubs by remember { mutableStateOf(externalSubs) }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(initialVideo.resumePositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var hudVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var openMenu by remember { mutableStateOf<String?>(null) }
    var subSizeSp by remember { mutableFloatStateOf(22f) }
    var subColor by remember { mutableStateOf(Color.White) }

    var audioTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var subTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var selectedAudioIdx by remember { mutableIntStateOf(0) }
    var selectedSubIdx by remember { mutableIntStateOf(0) }
    var currentTracksSnapshot by remember { mutableStateOf(Tracks.EMPTY) }

    val exoPlayer = remember {
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        ExoPlayer.Builder(context, renderersFactory).build()
    }

    fun wakeHud() {
        hudVisible = true
        lastInteraction = System.currentTimeMillis()
    }

    fun loadMediaIntoPlayer(entry: MediaEntry, subs: List<SubtitleFile>) {
        val subConfigs = subs.map { sf ->
            val mime = when {
                sf.name.endsWith(".vtt", true) -> MimeTypes.TEXT_VTT
                sf.name.endsWith(".ass", true) || sf.name.endsWith(".ssa", true) -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sf.url))
                .setMimeType(mime)
                .setLanguage("en")
                .setLabel("SRT: ${sf.name}")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }

        val item = MediaItem.Builder()
            .setUri(entry.url)
            .setSubtitleConfigurations(subConfigs)
            .build()

        exoPlayer.setMediaItem(item, entry.resumePositionMs)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    LaunchedEffect(activeEntry.url) {
        loadMediaIntoPlayer(activeEntry, activeSubs)
        stageFocus.requestFocus()
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_ENDED && currentIdx < playlist.size - 1) {
                    val next = playlist[currentIdx + 1]
                    currentIdx += 1
                    activeEntry = next
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracksSnapshot = tracks
                val aList = mutableListOf<TrackOption>()
                val sList = mutableListOf<TrackOption>()

                tracks.groups.forEachIndexed { gIdx, group ->
                    if (group.type == C.TRACK_TYPE_AUDIO) {
                        for (tIdx in 0 until group.length) {
                            val fmt = group.getTrackFormat(tIdx)
                            val label = listOfNotNull(
                                fmt.label ?: fmt.language?.uppercase() ?: "Audio ${aList.size + 1}",
                                fmt.sampleMimeType?.substringAfterLast('/')?.uppercase(),
                                if (fmt.channelCount > 0) "${fmt.channelCount}ch" else null
                            ).joinToString(" • ")
                            if (group.isTrackSelected(tIdx)) selectedAudioIdx = aList.size
                            aList.add(TrackOption(label, gIdx, tIdx))
                        }
                    } else if (group.type == C.TRACK_TYPE_TEXT) {
                        for (tIdx in 0 until group.length) {
                            val fmt = group.getTrackFormat(tIdx)
                            val isForced = (fmt.selectionFlags and C.SELECTION_FLAG_FORCED) != 0
                            if (fmt.sampleMimeType == MimeTypes.APPLICATION_PGS) continue
                            val baseLabel = fmt.label ?: fmt.language?.uppercase() ?: "Subtitle ${sList.size + 1}"
                            val label = if (isForced && !baseLabel.contains("Forced", true)) "$baseLabel [Forced]" else baseLabel
                            if (group.isTrackSelected(tIdx)) selectedSubIdx = sList.size
                            sList.add(TrackOption(label, gIdx, tIdx))
                        }
                    }
                }
                audioTracks = aList
                subTracks = sList
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            repo.saveProgress(activeEntry, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            if (isPlaying && positionMs > 5_000L && (positionMs / 1000) % 5L == 0L) {
                repo.saveProgress(activeEntry, positionMs, durationMs)
            }
            if (hudVisible && isPlaying && openMenu == null && System.currentTimeMillis() - lastInteraction > 4000L) {
                hudVisible = false
            }
        }
    }

    BackHandler {
        when {
            openMenu != null -> {
                openMenu = null
                stageFocus.requestFocus()
            }
            hudVisible -> hudVisible = false
            else -> {
                repo.saveProgress(activeEntry, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
                onClose()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(stageFocus)
            .focusable()
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false
                wakeHud()
                if (openMenu != null) return@onKeyEvent false

                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        exoPlayer.seekTo((exoPlayer.currentPosition + 15_000L).coerceAtMost(durationMs.coerceAtLeast(0L)))
                        true
                    }
                    else -> false
                }
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { view ->
                view.subtitleView?.apply {
                    setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, subSizeSp)
                    setStyle(
                        CaptionStyleCompat(
                            subColor.toArgb(),
                            android.graphics.Color.argb(175, 0, 0, 0),
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                            android.graphics.Color.BLACK,
                            Typeface.DEFAULT_BOLD
                        )
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (isBuffering) {
            CircularProgressIndicator(
                color = Color(0xFFE50914),
                modifier = Modifier.align(Alignment.Center).size(54.dp)
            )
        }

        if (hudVisible || openMenu != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xDD000000), Color.Transparent)))
                    .padding(horizontal = 40.dp, vertical = 24.dp)
                    .align(Alignment.TopCenter)
            ) {
                Column {
                    Text(activeEntry.title, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "◄ / ► Seek 10s-15s   •   OK Play/Pause   •   ▼ Controls & Audio/CC",
                        color = Color(0xFFB4B4BE),
                        fontSize = 12.sp
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE000000))))
                    .padding(horizontal = 40.dp, vertical = 24.dp)
                    .align(Alignment.BottomCenter)
            ) {
                val progress = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(formatMs(positionMs), color = Color.White, fontSize = 13.sp)
                    Box(
                        modifier = Modifier.weight(1f).padding(horizontal = 14.dp).height(7.dp).clip(RoundedCornerShape(99.dp)).background(Color(0x44FFFFFF))
                    ) {
                        Box(modifier = Modifier.fillMaxWidth(progress).fillMaxHeight().background(Color(0xFFE50914)))
                    }
                    Text(formatMs(durationMs), color = Color.White, fontSize = 13.sp)
                }

                Spacer(Modifier.height(14.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                        colors = ButtonDefaults.colors(containerColor = Color(0xFFE50914), contentColor = Color.White)
                    ) {
                        Text(if (isPlaying) "Pause" else "Play", fontWeight = FontWeight.Bold)
                    }

                    Button(onClick = { openMenu = if (openMenu == "audio") null else "audio" }) {
                        Text("Audio (${audioTracks.size})")
                    }

                    Button(onClick = { openMenu = if (openMenu == "subs") null else "subs" }) {
                        Text(if (selectedSubIdx >= 0 && subTracks.isNotEmpty()) "CC: On" else "CC: Off")
                    }

                    Button(onClick = { openMenu = if (openMenu == "style") null else "style" }) {
                        Text("CC Size & Color")
                    }

                    if (currentIdx < playlist.size - 1) {
                        Button(onClick = {
                            val next = playlist[currentIdx + 1]
                            currentIdx += 1
                            activeEntry = next
                        }) {
                            Text("Next Episode ⏭")
                        }
                    }

                    Button(onClick = {
                        repo.saveProgress(activeEntry, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
                        onClose()
                    }) {
                        Text("Exit")
                    }
                }
            }
        }

        if (openMenu != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 48.dp)
                    .width(340.dp)
                    .heightIn(max = 380.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xF21A1A20))
                    .padding(16.dp)
            ) {
                when (openMenu) {
                    "audio" -> {
                        Column {
                            Text("Select Audio Track", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(10.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                itemsIndexed(audioTracks) { idx, track ->
                                    Button(
                                        onClick = {
                                            val grp = currentTracksSnapshot.groups[track.groupIndex].mediaTrackGroup
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setOverrideForType(TrackSelectionOverride(grp, track.trackIndex))
                                                .build()
                                            selectedAudioIdx = idx
                                            openMenu = null
                                            stageFocus.requestFocus()
                                        },
                                        colors = ButtonDefaults.colors(
                                            containerColor = if (idx == selectedAudioIdx) Color(0xFFE50914) else Color(0xFF2B2B34)
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(track.label, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }

                    "subs" -> {
                        Column {
                            Text("Select Subtitles", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(10.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    Button(
                                        onClick = {
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .build()
                                            selectedSubIdx = -1
                                            openMenu = null
                                            stageFocus.requestFocus()
                                        },
                                        colors = ButtonDefaults.colors(
                                            containerColor = if (selectedSubIdx == -1) Color(0xFFE50914) else Color(0xFF2B2B34)
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Off", fontSize = 13.sp)
                                    }
                                }
                                itemsIndexed(subTracks) { idx, track ->
                                    Button(
                                        onClick = {
                                            val grp = currentTracksSnapshot.groups[track.groupIndex].mediaTrackGroup
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                .setOverrideForType(TrackSelectionOverride(grp, track.trackIndex))
                                                .build()
                                            selectedSubIdx = idx
                                            openMenu = null
                                            stageFocus.requestFocus()
                                        },
                                        colors = ButtonDefaults.colors(
                                            containerColor = if (idx == selectedSubIdx) Color(0xFFE50914) else Color(0xFF2B2B34)
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(track.label, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }

                    "style" -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Subtitle Size & Color", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("S" to 17f, "M" to 22f, "L" to 28f, "XL" to 34f).forEach { (lbl, spVal) ->
                                    Button(
                                        onClick = { subSizeSp = spVal },
                                        colors = ButtonDefaults.colors(
                                            containerColor = if (subSizeSp == spVal) Color(0xFFE50914) else Color(0xFF2B2B34)
                                        )
                                    ) { Text(lbl) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("White" to Color.White, "Yellow" to Color(0xFFFACC15), "Cyan" to Color(0xFF38BDF8)).forEach { (name, col) ->
                                    Button(
                                        onClick = { subColor = col },
                                        colors = ButtonDefaults.colors(
                                            containerColor = if (subColor == col) Color(0xFFE50914) else Color(0xFF2B2B34)
                                        )
                                    ) { Text(name, fontSize = 12.sp) }
                                }
                            }
                            Button(
                                onClick = {
                                    openMenu = null
                                    stageFocus.requestFocus()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Done")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return "%d:%02d:%02d".format(h, m, s)
}
