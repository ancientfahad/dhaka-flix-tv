package com.dhakaflix.tv

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Looper
import android.util.TypedValue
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.ArrayList
import java.util.concurrent.atomic.AtomicLong

data class TrackOption(val label: String, val groupIndex: Int, val trackIndex: Int)

@OptIn(UnstableApi::class)
private class SubtitleOffsetRenderer(
    baseRenderer: Renderer,
    private val delayUsRef: AtomicLong
) : ForwardingRenderer(baseRenderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        val shiftedUs = (positionUs - delayUsRef.get()).coerceAtLeast(0L)
        super.render(shiftedUs, elapsedRealtimeUs)
    }
}

@OptIn(UnstableApi::class)
private class DhakaFlixRenderersFactory(
    context: Context,
    private val subtitleDelayUsRef: AtomicLong
) : DefaultRenderersFactory(context) {
    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_PREFER)
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>
    ) {
        val rawTextRenderers = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, rawTextRenderers)
        for (renderer in rawTextRenderers) {
            out.add(SubtitleOffsetRenderer(renderer, subtitleDelayUsRef))
        }
    }
}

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
    val lifecycleOwner = LocalLifecycleOwner.current

    val stageFocus = remember { FocusRequester() }
    val playBtnFocus = remember { FocusRequester() }
    val menuFirstItemFocus = remember { FocusRequester() }

    var currentIdx by remember { mutableIntStateOf(initialIndex) }
    var activeEntry by remember { mutableStateOf(initialVideo) }
    val activeSubs by remember { mutableStateOf(externalSubs) }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(initialVideo.resumePositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableLongStateOf(0L) }

    var hudVisible by remember { mutableStateOf(true) }
    var stageHasFocus by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Single unified menu: null | "audio" | "cc"
    var openMenu by remember { mutableStateOf<String?>(null) }
    var ccSection by remember { mutableStateOf("tracks") } // tracks | sync | style

    val subtitleDelayUsRef = remember { AtomicLong(0L) }
    var subtitleDelayMs by remember { mutableLongStateOf(0L) }

    var subSizeSp by remember { mutableFloatStateOf(if (isTelevision) 24f else 18f) }
    var subColor by remember { mutableStateOf(Color.White) }

    var audioTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var subTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var selectedAudioIdx by remember { mutableIntStateOf(0) }
    var selectedSubIdx by remember { mutableIntStateOf(0) }
    var currentTracksSnapshot by remember { mutableStateOf(Tracks.EMPTY) }

    val exoPlayer = remember {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(25_000)

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)

        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory, extractorsFactory)
        val renderersFactory = DhakaFlixRenderersFactory(context, subtitleDelayUsRef)

        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(15_000L)
            .build()
    }

    fun wakeHud(focusControlsOnTv: Boolean = false) {
        hudVisible = true
        lastInteraction = System.currentTimeMillis()
        if (focusControlsOnTv && isTelevision) {
            runCatching { playBtnFocus.requestFocus() }
        }
    }

    var lastSeekAtMs by remember { mutableLongStateOf(0L) }

    fun seekToMs(targetMs: Long) {
        wakeHud()
        val rawDur = exoPlayer.duration
        val effectiveDur = if (rawDur != C.TIME_UNSET && rawDur > 0L) rawDur else durationMs
        val clamped = if (effectiveDur > 0L) {
            targetMs.coerceIn(0L, effectiveDur)
        } else {
            targetMs.coerceAtLeast(0L)
        }
        lastSeekAtMs = System.currentTimeMillis()
        positionMs = clamped
        scrubPreviewMs = clamped
        exoPlayer.seekTo(clamped)
    }

    fun seekRelative(deltaMs: Long) {
        val basePos = if (isScrubbing) scrubPreviewMs else exoPlayer.currentPosition.coerceAtLeast(positionMs)
        seekToMs(basePos + deltaMs)
    }

    fun applySubtitleTrackSelection(index: Int) {
        if (index < 0 || index >= subTracks.size) {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            selectedSubIdx = -1
            return
        }
        val track = subTracks[index]
        if (track.groupIndex < currentTracksSnapshot.groups.size) {
            val grp = currentTracksSnapshot.groups[track.groupIndex].mediaTrackGroup
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(grp, track.trackIndex))
                .build()
            selectedSubIdx = index
        }
    }

    fun adjustSubtitleDelay(deltaMs: Long, reset: Boolean = false) {
        wakeHud()
        subtitleDelayMs = if (reset) 0L else (subtitleDelayMs + deltaMs).coerceIn(-60_000L, 60_000L)
        subtitleDelayUsRef.set(subtitleDelayMs * 1_000L)
        // Re-apply active text track override so renderer picks up new offset immediately without needing Off -> On
        if (selectedSubIdx >= 0 && selectedSubIdx < subTracks.size) {
            applySubtitleTrackSelection(selectedSubIdx)
        }
    }

    fun saveCurrentProgress() {
        val dur = exoPlayer.duration.let { if (it == C.TIME_UNSET || it < 0L) 0L else it }
        repo.saveProgress(activeEntry, exoPlayer.currentPosition.coerceAtLeast(0L), dur)
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    saveCurrentProgress()
                    exoPlayer.playWhenReady = false
                    exoPlayer.pause()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun loadMediaIntoPlayer(entry: MediaEntry, subs: List<SubtitleFile>) {
        subtitleDelayMs = 0L
        subtitleDelayUsRef.set(0L)

        val subConfigs = subs.mapIndexed { idx, sf ->
            val mime = when {
                sf.name.endsWith(".vtt", true) -> MimeTypes.TEXT_VTT
                sf.name.endsWith(".ass", true) || sf.name.endsWith(".ssa", true) -> MimeTypes.TEXT_SSA
                else -> MimeTypes.APPLICATION_SUBRIP
            }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sf.url))
                .setMimeType(mime)
                .setLanguage("en")
                .setLabel("SRT: ${sf.name}")
                .setSelectionFlags(if (idx == 0) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }

        val item = MediaItem.Builder()
            .setUri(entry.url)
            .setSubtitleConfigurations(subConfigs)
            .build()

        if (entry.resumePositionMs > 5_000L) {
            exoPlayer.setMediaItem(item, entry.resumePositionMs)
        } else {
            exoPlayer.setMediaItem(item)
        }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    LaunchedEffect(activeEntry.url, currentIdx) {
        loadMediaIntoPlayer(activeEntry, activeSubs)
        delay(150)
        runCatching { stageFocus.requestFocus() }
    }

    LaunchedEffect(openMenu, ccSection) {
        if (openMenu != null && isTelevision) {
            delay(120)
            runCatching { menuFirstItemFocus.requestFocus() }
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) {
                    val d = exoPlayer.duration
                    if (d != C.TIME_UNSET && d > 0L) durationMs = d
                }
                if (state == Player.STATE_ENDED && currentIdx < playlist.size - 1) {
                    val next = playlist[currentIdx + 1]
                    currentIdx += 1
                    activeEntry = next.copy(resumePositionMs = 0L)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracksSnapshot = tracks
                val aList = mutableListOf<TrackOption>()
                val sList = mutableListOf<TrackOption>()
                var anySubSelected = false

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
                            if (fmt.sampleMimeType == MimeTypes.APPLICATION_PGS) continue
                            val isForced = (fmt.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 ||
                                (fmt.label?.contains("forced", ignoreCase = true) == true)
                            val baseLabel = fmt.label ?: fmt.language?.uppercase() ?: "Subtitle ${sList.size + 1}"
                            val label = if (isForced && !baseLabel.contains("Forced", true)) "$baseLabel [Forced]" else baseLabel
                            if (group.isTrackSelected(tIdx)) {
                                selectedSubIdx = sList.size
                                anySubSelected = true
                            }
                            sList.add(TrackOption(label, gIdx, tIdx))
                        }
                    }
                }
                audioTracks = aList
                subTracks = sList

                if (!anySubSelected && selectedSubIdx >= 0 && sList.isNotEmpty()) {
                    val bestIdx = sList.indexOfFirst {
                        !it.label.contains("Forced", true) &&
                            (it.label.contains("EN", true) || it.label.contains("SRT:", true))
                    }.takeIf { it >= 0 } ?: sList.indexOfFirst { !it.label.contains("Forced", true) }.takeIf { it >= 0 } ?: 0

                    selectedSubIdx = bestIdx
                    val chosen = sList[bestIdx]
                    val grp = tracks.groups[chosen.groupIndex].mediaTrackGroup
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(grp, chosen.trackIndex))
                        .build()
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            saveCurrentProgress()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            delay(500)
            tick++
            if (!isScrubbing && System.currentTimeMillis() - lastSeekAtMs > 900L) {
                val livePos = exoPlayer.currentPosition
                if (livePos >= 0L) positionMs = livePos
            }
            val rawDur = exoPlayer.duration
            if (rawDur != C.TIME_UNSET && rawDur > 0L) {
                durationMs = rawDur
            }
            if (isPlaying && positionMs > 5_000L && tick % 10 == 0) {
                saveCurrentProgress()
            }
            if (hudVisible && isPlaying && !isScrubbing && openMenu == null &&
                System.currentTimeMillis() - lastInteraction > 4500L
            ) {
                hudVisible = false
                if (isTelevision) runCatching { stageFocus.requestFocus() }
            }
        }
    }

    BackHandler {
        when {
            openMenu != null -> {
                openMenu = null
                if (isTelevision) runCatching { playBtnFocus.requestFocus() }
            }
            hudVisible && isTelevision && !stageHasFocus -> {
                hudVisible = false
                runCatching { stageFocus.requestFocus() }
            }
            else -> {
                saveCurrentProgress()
                exoPlayer.pause()
                onClose()
            }
        }
    }

    val edgePad = if (isTelevision) 38.dp else 18.dp
    val syncSign = if (subtitleDelayMs > 0) "+" else ""

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent {
                if (it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    lastInteraction = System.currentTimeMillis()
                }
                false
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                    isFocusable = false
                    isFocusableInTouchMode = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
            },
            update = { view ->
                view.subtitleView?.apply {
                    setApplyEmbeddedStyles(false)
                    setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subSizeSp)
                    setStyle(
                        CaptionStyleCompat(
                            subColor.toArgb(),
                            android.graphics.Color.argb(185, 0, 0, 0),
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                            android.graphics.Color.BLACK,
                            Typeface.DEFAULT_BOLD
                        )
                    )
                    invalidate()
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(stageFocus)
                .onFocusChanged { stageHasFocus = it.isFocused }
                .onKeyEvent { event ->
                    if (!stageHasFocus || openMenu != null) return@onKeyEvent false
                    if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false

                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            wakeHud()
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            seekRelative(-10_000L)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            seekRelative(15_000L)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU -> {
                            wakeHud(focusControlsOnTv = true)
                            true
                        }
                        else -> false
                    }
                }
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
        )

        if (isBuffering) {
            CircularProgressIndicator(
                color = Color(0xFFE50914),
                modifier = Modifier.align(Alignment.Center).size(54.dp)
            )
        }

        if (hudVisible || openMenu != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xE6000000), Color.Transparent)))
                    .padding(horizontal = edgePad, vertical = 18.dp)
                    .align(Alignment.TopCenter)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeEntry.title,
                        color = Color.White,
                        fontSize = if (isTelevision) 20.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    if (isTelevision) {
                        Text(
                            text = if (stageHasFocus)
                                "◄ / ► Seek 10s/15s  •  OK Play/Pause  •  ▼ Controls"
                            else
                                "◄ / ► Select Control  •  OK Confirm  •  ▲ Fullscreen",
                            color = Color(0xFFD4D4DC),
                            fontSize = 12.sp
                        )
                    }
                }
                CinemaActionButton(
                    text = "Exit",
                    icon = Icons.Rounded.Close,
                    onClick = {
                        saveCurrentProgress()
                        exoPlayer.pause()
                        onClose()
                    }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF2000000))))
                    .padding(horizontal = edgePad, vertical = 16.dp)
                    .align(Alignment.BottomCenter)
                    .onKeyEvent { event ->
                        if (isTelevision && openMenu == null &&
                            event.nativeKeyEvent.action == KeyEvent.ACTION_DOWN &&
                            event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_UP
                        ) {
                            runCatching { stageFocus.requestFocus() }
                            true
                        } else {
                            false
                        }
                    }
            ) {
                val displayPos = if (isScrubbing) scrubPreviewMs else positionMs
                val sliderFraction = if (durationMs > 0L) (displayPos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(formatMs(displayPos), color = Color.White, fontSize = 12.sp)
                    var barWidthPx by remember { mutableFloatStateOf(1f) }
                    var barFocused by remember { mutableStateOf(false) }

                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp)
                            .height(28.dp)
                            .onFocusChanged { barFocused = it.isFocused }
                            .onKeyEvent { event ->
                                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false
                                when (event.nativeKeyEvent.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                                        seekRelative(-10_000L)
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                        seekRelative(15_000L)
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusable()
                            .pointerInput(durationMs) {
                                detectTapGestures { offset ->
                                    val effDur = if (exoPlayer.duration != C.TIME_UNSET && exoPlayer.duration > 0L) exoPlayer.duration else durationMs
                                    val w = size.width.coerceAtLeast(1).toFloat()
                                    val frac = (offset.x / w).coerceIn(0f, 1f)
                                    if (effDur > 0L) {
                                        seekToMs((frac * effDur).toLong())
                                    } else {
                                        seekRelative(if (frac >= 0.5f) 15_000L else -10_000L)
                                    }
                                }
                            }
                            .pointerInput(durationMs) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        wakeHud()
                                        barWidthPx = size.width.coerceAtLeast(1).toFloat()
                                        val effDur = if (exoPlayer.duration != C.TIME_UNSET && exoPlayer.duration > 0L) exoPlayer.duration else durationMs
                                        if (effDur > 0L) {
                                            isScrubbing = true
                                            val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                                            scrubPreviewMs = (frac * effDur).toLong()
                                        }
                                    },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        wakeHud()
                                        val effDur = if (exoPlayer.duration != C.TIME_UNSET && exoPlayer.duration > 0L) exoPlayer.duration else durationMs
                                        if (effDur > 0L) {
                                            isScrubbing = true
                                            val frac = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                                            scrubPreviewMs = (frac * effDur).toLong()
                                        }
                                    },
                                    onDragEnd = {
                                        val effDur = if (exoPlayer.duration != C.TIME_UNSET && exoPlayer.duration > 0L) exoPlayer.duration else durationMs
                                        if (isScrubbing && effDur > 0L) {
                                            seekToMs(scrubPreviewMs)
                                        }
                                        isScrubbing = false
                                    },
                                    onDragCancel = {
                                        isScrubbing = false
                                    }
                                )
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (barFocused || isScrubbing) 9.dp else 6.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (barFocused) Color(0x66FFFFFF) else Color(0x44FFFFFF))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(sliderFraction)
                                    .fillMaxHeight()
                                    .background(if (barFocused) Color.White else Color(0xFFE50914))
                            )
                        }
                    }
                    Text(formatMs(durationMs), color = Color.White, fontSize = 12.sp)
                }

                if (isTelevision) Spacer(Modifier.height(12.dp))

                // Modern Icon Control Deck (Single unified CC button!)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    CinemaActionButton(
                        text = if (isPlaying) "Pause" else "Play",
                        icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        isPrimary = true,
                        modifier = Modifier.focusRequester(playBtnFocus),
                        onClick = {
                            wakeHud()
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        }
                    )

                    CinemaActionButton(
                        text = "-10s",
                        icon = Icons.Rounded.Replay10,
                        onClick = { seekRelative(-10_000L) }
                    )

                    CinemaActionButton(
                        text = "+15s",
                        icon = Icons.Rounded.Forward10,
                        onClick = { seekRelative(15_000L) }
                    )

                    CinemaActionButton(
                        text = "Audio",
                        icon = Icons.Rounded.Audiotrack,
                        isSelected = openMenu == "audio",
                        onClick = {
                            wakeHud()
                            openMenu = if (openMenu == "audio") null else "audio"
                        }
                    )

                    CinemaActionButton(
                        text = if (subtitleDelayMs != 0L) "CC ($syncSign${"%.1f".format(subtitleDelayMs / 1000.0)}s)" else "CC",
                        icon = Icons.Rounded.Subtitles,
                        isSelected = openMenu == "cc" || subtitleDelayMs != 0L,
                        onClick = {
                            wakeHud()
                            if (openMenu == "cc") openMenu = null else {
                                ccSection = "tracks"
                                openMenu = "cc"
                            }
                        }
                    )

                    if (currentIdx < playlist.size - 1) {
                        CinemaActionButton(
                            text = "Next",
                            icon = Icons.Rounded.SkipNext,
                            onClick = {
                                val next = playlist[currentIdx + 1]
                                currentIdx += 1
                                activeEntry = next.copy(resumePositionMs = 0L)
                            }
                        )
                    }
                }
            }
        }

        // Unified Popover for Audio & Single CC Menu (Tracks, Sync & Size/Color)
        if (openMenu != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(min = 320.dp, max = 420.dp)
                    .heightIn(max = 380.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF8181820))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(18.dp)
            ) {
                when (openMenu) {
                    "audio" -> {
                        Column {
                            Text("Audio Track", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(12.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(audioTracks) { idx, track ->
                                    CinemaActionButton(
                                        text = track.label,
                                        icon = Icons.Rounded.VolumeUp,
                                        isSelected = idx == selectedAudioIdx,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(if (idx == 0) Modifier.focusRequester(menuFirstItemFocus) else Modifier),
                                        onClick = {
                                            val grp = currentTracksSnapshot.groups[track.groupIndex].mediaTrackGroup
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setOverrideForType(TrackSelectionOverride(grp, track.trackIndex))
                                                .build()
                                            selectedAudioIdx = idx
                                            openMenu = null
                                            if (isTelevision) runCatching { playBtnFocus.requestFocus() }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    "cc" -> {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CinemaActionButton(
                                    text = "Tracks",
                                    icon = Icons.Rounded.ClosedCaption,
                                    isSelected = ccSection == "tracks",
                                    modifier = Modifier.focusRequester(menuFirstItemFocus),
                                    onClick = { ccSection = "tracks" }
                                )
                                CinemaActionButton(
                                    text = "Sync",
                                    icon = Icons.Rounded.Sync,
                                    isSelected = ccSection == "sync",
                                    onClick = { ccSection = "sync" }
                                )
                                CinemaActionButton(
                                    text = "Style",
                                    icon = Icons.Rounded.FormatSize,
                                    isSelected = ccSection == "style",
                                    onClick = { ccSection = "style" }
                                )
                            }

                            when (ccSection) {
                                "tracks" -> {
                                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f, fill = false)) {
                                        item {
                                            CinemaActionButton(
                                                text = "Subtitles Off",
                                                icon = Icons.Rounded.SubtitlesOff,
                                                isSelected = selectedSubIdx == -1,
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = {
                                                    applySubtitleTrackSelection(-1)
                                                    openMenu = null
                                                    if (isTelevision) runCatching { playBtnFocus.requestFocus() }
                                                }
                                            )
                                        }
                                        itemsIndexed(subTracks) { idx, track ->
                                            CinemaActionButton(
                                                text = track.label,
                                                icon = Icons.Rounded.Subtitles,
                                                isSelected = idx == selectedSubIdx,
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = {
                                                    applySubtitleTrackSelection(idx)
                                                    openMenu = null
                                                    if (isTelevision) runCatching { playBtnFocus.requestFocus() }
                                                }
                                            )
                                        }
                                    }
                                }

                                "sync" -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text(
                                            text = "Offset: $syncSign${"%.1f".format(subtitleDelayMs / 1000.0)}s",
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            CinemaActionButton(text = "-0.5s", onClick = { adjustSubtitleDelay(-500L) })
                                            CinemaActionButton(text = "-0.1s", onClick = { adjustSubtitleDelay(-100L) })
                                            CinemaActionButton(text = "0s", isSelected = subtitleDelayMs == 0L, onClick = { adjustSubtitleDelay(0L, reset = true) })
                                            CinemaActionButton(text = "+0.1s", onClick = { adjustSubtitleDelay(100L) })
                                            CinemaActionButton(text = "+0.5s", onClick = { adjustSubtitleDelay(500L) })
                                        }
                                    }
                                }

                                "style" -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text("Font Size", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("S" to 15f, "M" to 20f, "L" to 26f, "XL" to 32f).forEach { (lbl, spVal) ->
                                                CinemaActionButton(
                                                    text = lbl,
                                                    isSelected = subSizeSp == spVal,
                                                    onClick = { subSizeSp = spVal }
                                                )
                                            }
                                        }
                                        Text("Text Color", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("White" to Color.White, "Yellow" to Color(0xFFFACC15), "Cyan" to Color(0xFF38BDF8)).forEach { (name, col) ->
                                                CinemaActionButton(
                                                    text = name,
                                                    isSelected = subColor == col,
                                                    onClick = { subColor = col }
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            CinemaActionButton(
                                text = "Done",
                                icon = Icons.Rounded.Check,
                                isPrimary = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    openMenu = null
                                    if (isTelevision) runCatching { playBtnFocus.requestFocus() }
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
