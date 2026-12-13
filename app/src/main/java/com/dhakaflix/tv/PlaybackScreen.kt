package com.dhakaflix.tv

import android.graphics.Typeface
import android.net.Uri
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import kotlinx.coroutines.delay

data class TrackOption(val label: String, val groupIndex: Int, val trackIndex: Int)

@OptIn(UnstableApi::class)
@Composable
fun PlaybackScreen(
    initialVideo: MediaEntry,
    playlist: List<MediaEntry>,
    initialIndex: Int,
    externalSubs: List<SubtitleFile>,
    isTelevision: Boolean,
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
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableLongStateOf(0L) }

    var hudVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var openMenu by remember { mutableStateOf<String?>(null) }
    var subSizeSp by remember { mutableFloatStateOf(if (isTelevision) 24f else 19f) }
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
            if (!isScrubbing) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            }
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            if (isPlaying && positionMs > 5_000L && (positionMs / 1000) % 5L == 0L) {
                repo.saveProgress(activeEntry, positionMs, durationMs)
            }
            if (hudVisible && isPlaying && !isScrubbing && openMenu == null && System.currentTimeMillis() - lastInteraction > 4200L) {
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
            hudVisible && isTelevision -> hudVisible = false
            else -> {
                repo.saveProgress(activeEntry, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
                onClose()
            }
        }
    }

    val edgePad = if (isTelevision) 38.dp else 18.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(stageFocus)
            .focusable()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (openMenu != null) {
                    openMenu = null
                } else {
                    hudVisible = !hudVisible
                    if (hudVisible) lastInteraction = System.currentTimeMillis()
                }
            }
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
                        positionMs = exoPlayer.currentPosition
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        exoPlayer.seekTo((exoPlayer.currentPosition + 15_000L).coerceAtMost(durationMs.coerceAtLeast(0L)))
                        positionMs = exoPlayer.currentPosition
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
            // Top Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xDD000000), Color.Transparent)))
                    .padding(horizontal = edgePad, vertical = 18.dp)
                    .align(Alignment.TopCenter)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(activeEntry.title, color = Color.White, fontSize = if (isTelevision) 20.sp else 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    if (isTelevision) {
                        Text(
                            "◄ / ► Seek 10s-15s  •  OK Play/Pause  •  ▼ Audio & Subtitles",
                            color = Color(0xFFB4B4BE),
                            fontSize = 12.sp
                        )
                    }
                }
                HybridPillButton(
                    text = "✕ Close",
                    onClick = {
                        repo.saveProgress(activeEntry, exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
                        onClose()
                    }
                )
            }

            // Bottom Scrubber & Touch/D-Pad Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE000000))))
                    .padding(horizontal = edgePad, vertical = 16.dp)
                    .align(Alignment.BottomCenter)
            ) {
                val displayPos = if (isScrubbing) scrubPreviewMs else positionMs
                val sliderFraction = if (durationMs > 0) (displayPos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(formatMs(displayPos), color = Color.White, fontSize = 12.sp)
                    Slider(
                        value = sliderFraction,
                        onValueChange = { frac ->
                            wakeHud()
                            isScrubbing = true
                            scrubPreviewMs = (frac * durationMs).toLong()
                        },
                        onValueChangeFinished = {
                            exoPlayer.seekTo(scrubPreviewMs)
                            positionMs = scrubPreviewMs
                            isScrubbing = false
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFE50914),
                            activeTrackColor = Color(0xFFE50914),
                            inactiveTrackColor = Color(0x44FFFFFF)
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                    )
                    Text(formatMs(durationMs), color = Color.White, fontSize = 12.sp)
                }

                // Horizontally scrollable button bar so narrow phone screens never clip controls
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    HybridPillButton(
                        text = if (isPlaying) "⏸ Pause" else "▶ Play",
                        isPrimary = true,
                        onClick = {
                            wakeHud()
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        }
                    )

                    HybridPillButton(
                        text = "⏪ 10s",
                        onClick = {
                            wakeHud()
                            exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                            positionMs = exoPlayer.currentPosition
                        }
                    )

                    HybridPillButton(
                        text = "15s ⏩",
                        onClick = {
                            wakeHud()
                            exoPlayer.seekTo((exoPlayer.currentPosition + 15_000L).coerceAtMost(durationMs.coerceAtLeast(0L)))
                            positionMs = exoPlayer.currentPosition
                        }
                    )

                    HybridPillButton(
                        text = "Audio (${audioTracks.size})",
                        isSelected = openMenu == "audio",
                        onClick = {
                            wakeHud()
                            openMenu = if (openMenu == "audio") null else "audio"
                        }
                    )

                    HybridPillButton(
                        text = if (selectedSubIdx >= 0 && subTracks.isNotEmpty()) "CC: On" else "CC: Off",
                        isSelected = openMenu == "subs",
                        onClick = {
                            wakeHud()
                            openMenu = if (openMenu == "subs") null else "subs"
                        }
                    )

                    HybridPillButton(
                        text = "CC Style",
                        isSelected = openMenu == "style",
                        onClick = {
                            wakeHud()
                            openMenu = if (openMenu == "style") null else "style"
                        }
                    )

                    if (currentIdx < playlist.size - 1) {
                        HybridPillButton(
                            text = "Next Ep ⏭",
                            onClick = {
                                val next = playlist[currentIdx + 1]
                                currentIdx += 1
                                activeEntry = next
                            }
                        )
                    }
                }
            }
        }

        // Popover Dialog for Audio, Subtitles & Styling
        if (openMenu != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(min = 280.dp, max = 360.dp)
                    .heightIn(max = 320.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF51A1A22))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(16.dp)
            ) {
                when (openMenu) {
                    "audio" -> {
                        Column {
                            Text("Select Audio Track", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(10.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(audioTracks) { idx, track ->
                                    HybridPillButton(
                                        text = track.label,
                                        isSelected = idx == selectedAudioIdx,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            val grp = currentTracksSnapshot.groups[track.groupIndex].mediaTrackGroup
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setOverrideForType(TrackSelectionOverride(grp, track.trackIndex))
                                                .build()
                                            selectedAudioIdx = idx
                                            openMenu = null
                                            stageFocus.requestFocus()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    "subs" -> {
                        Column {
                            Text("Select Subtitles", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(10.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    HybridPillButton(
                                        text = "Off",
                                        isSelected = selectedSubIdx == -1,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .build()
                                            selectedSubIdx = -1
                                            openMenu = null
                                            stageFocus.requestFocus()
                                        }
                                    )
                                }
                                itemsIndexed(subTracks) { idx, track ->
                                    HybridPillButton(
                                        text = track.label,
                                        isSelected = idx == selectedSubIdx,
                                        modifier = Modifier.fillMaxWidth(),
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
                                        }
                                    )
                                }
                            }
                        }
                    }

                    "style" -> {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Subtitle Size & Color", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("S" to 16f, "M" to 21f, "L" to 27f, "XL" to 33f).forEach { (lbl, spVal) ->
                                    HybridPillButton(
                                        text = lbl,
                                        isSelected = subSizeSp == spVal,
                                        onClick = { subSizeSp = spVal }
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("White" to Color.White, "Yellow" to Color(0xFFFACC15), "Cyan" to Color(0xFF38BDF8)).forEach { (name, col) ->
                                    HybridPillButton(
                                        text = name,
                                        isSelected = subColor == col,
                                        onClick = { subColor = col }
                                    )
                                }
                            }
                            HybridPillButton(
                                text = "Done",
                                isPrimary = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    openMenu = null
                                    stageFocus.requestFocus()
                                }
                            )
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
