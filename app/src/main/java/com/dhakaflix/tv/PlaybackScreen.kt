package com.dhakaflix.tv

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.util.ArrayList
import java.util.concurrent.atomic.AtomicLong

data class TrackOption(val label: String, val groupIndex: Int, val trackIndex: Int)

// Live Zero-Rebuffering Subtitle Offset Renderer (shifts embedded MKV & external SRT cues in real time!)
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
    var activeSubs by remember { mutableStateOf(externalSubs) }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(initialVideo.resumePositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableLongStateOf(0L) }

    var hudVisible by remember { mutableStateOf(true) }
    var stageHasFocus by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Active Menu: null | "audio" | "subs" | "sync" | "style"
    var openMenu by remember { mutableStateOf<String?>(null) }

    // Live Subtitle Delay (in milliseconds; +500ms delays subtitles by 0.5s, -500ms shows them 0.5s earlier)
    val subtitleDelayUsRef = remember { AtomicLong(0L) }
    var subtitleDelayMs by remember { mutableLongStateOf(0L) }

    var subSizeSp by remember { mutableFloatStateOf(if (isTelevision) 24f else 19f) }
    var subColor by remember { mutableStateOf(Color.White) }

    var audioTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var subTracks by remember { mutableStateOf<List<TrackOption>>(emptyList()) }
    var selectedAudioIdx by remember { mutableIntStateOf(0) }
    var selectedSubIdx by remember { mutableIntStateOf(0) }
    var currentTracksSnapshot by remember { mutableStateOf(Tracks.EMPTY) }

    // Build ExoPlayer with reliable HTTP byte-range seeking, MKV/MP4 extractors & FFmpeg 5.1 audio + Live Subtitle Sync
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

    // Safe relative seeking that NEVER clamps to 0L when duration is still loading or C.TIME_UNSET!
    fun seekRelative(deltaMs: Long) {
        wakeHud()
        val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
        val rawDur = exoPlayer.duration
        val target = if (rawDur != C.TIME_UNSET && rawDur > 0L) {
            (cur + deltaMs).coerceIn(0L, rawDur)
        } else {
            (cur + deltaMs).coerceAtLeast(0L)
        }
        exoPlayer.seekTo(target)
        positionMs = target
    }

    fun adjustSubtitleDelay(deltaMs: Long, reset: Boolean = false) {
        wakeHud()
        subtitleDelayMs = if (reset) 0L else (subtitleDelayMs + deltaMs).coerceIn(-60_000L, 60_000L)
        subtitleDelayUsRef.set(subtitleDelayMs * 1_000L)
        // Micro-nudge subtitle renderer if paused so user sees updated cue immediately
        if (!exoPlayer.isPlaying) {
            exoPlayer.seekTo(exoPlayer.currentPosition)
        }
    }

    fun saveCurrentProgress() {
        val dur = exoPlayer.duration.let { if (it == C.TIME_UNSET || it < 0L) 0L else it }
        repo.saveProgress(activeEntry, exoPlayer.currentPosition.coerceAtLeast(0L), dur)
    }

    // FIX #1: Immediately pause & save progress when user presses Google TV HOME button or switches apps!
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
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun loadMediaIntoPlayer(entry: MediaEntry, subs: List<SubtitleFile>) {
        // Reset subtitle offset for new movie/episode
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

    // Keyed strictly on URL + Episode index so saving history NEVER reloads the video from scratch!
    LaunchedEffect(activeEntry.url, currentIdx) {
        loadMediaIntoPlayer(activeEntry, activeSubs)
        delay(150)
        runCatching { stageFocus.requestFocus() }
    }

    // Auto-focus first item inside Audio/Subtitle/Sync popover on Google TV remote
    LaunchedEffect(openMenu) {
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

                // Smart auto-select non-forced English subtitle on first load so user doesn't have to toggle off/on!
                if (!anySubSelected && selectedSubIdx >= 0 && sList.isNotEmpty()) {
                    val bestIdx = sList.indexOfFirst {
                        !it.label.contains("Forced", true) &&
                            (it.label.contains("EN", true) || it.label.contains("SRT:", true))
                    }.takeIf { it >= 0 } ?: sList.indexOfFirst { !it.label.contains("Forced", true) }.takeIf { it >= 0 } ?: 0

                    val chosen = sList[bestIdx]
                    val grp = tracks.groups[chosen.groupIndex].mediaTrackGroup
                    selectedSubIdx = bestIdx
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

    // Smooth UI clock & idle HUD auto-hide
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            delay(500)
            tick++
            if (!isScrubbing) {
                positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            }
            val rawDur = exoPlayer.duration
            if (rawDur != C.TIME_UNSET && rawDur > 0L) {
                durationMs = rawDur
            }
            if (isPlaying && positionMs > 5_000L && tick % 10 == 0) {
                saveCurrentProgress()
            }
            // Only auto-hide HUD after 4.5s of inactivity when no menu is open
            if (hudVisible && isPlaying && !isScrubbing && openMenu == null &&
                System.currentTimeMillis() - lastInteraction > 4500L
            ) {
                hudVisible = false
                if (isTelevision) {
                    runCatching { stageFocus.requestFocus() }
                }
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
    val syncLabelText = if (subtitleDelayMs == 0L) "CC Sync" else "Sync: $syncSign${"%.1f".format(subtitleDelayMs / 1000.0)}s"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onKeyEvent {
                // Reset HUD idle timer whenever ANY remote button is pressed anywhere in the player
                if (it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    lastInteraction = System.currentTimeMillis()
                }
                false
            }
    ) {
        // 1. Video & Subtitle Surface (Explicitly non-focusable so PlayerView NEVER steals Google TV remote focus!)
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
                    setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, subSizeSp)
                    setStyle(
                        CaptionStyleCompat(
                            subColor.toArgb(),
                            android.graphics.Color.argb(180, 0, 0, 0),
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

        // 2. Invisible Fullscreen Remote/Touch Stage Catcher
        // When stage holds focus: Left/Right seeks immediately, OK pauses/plays, Up/Down reveals & focuses HUD buttons!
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

        // 3. Cinema HUD Overlay (Top Title + Bottom Scrubber & D-Pad Control Deck)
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
                                "◄ / ► Instant Seek 10s/15s   •   OK Play/Pause   •   Press ▼ to Highlight Player Controls"
                            else
                                "◄ / ► Navigate Controls   •   OK Select   •   Press ▲ to Return to Fullscreen Seek Mode",
                            color = Color(0xFFD4D4DC),
                            fontSize = 12.sp
                        )
                    }
                }
                HybridPillButton(
                    text = "✕ Exit",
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
                        // Pressing UP from the bottom button bar returns focus to fullscreen instant-seek stage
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
                    if (isTelevision) {
                        // Clean non-focus-trapping TV timeline bar (use -10s / +15s buttons or press ▲ then ◄/► to scrub rapidly)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 14.dp)
                                .height(7.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(Color(0x44FFFFFF))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(sliderFraction)
                                    .fillMaxHeight()
                                    .background(Color(0xFFE50914))
                            )
                        }
                    } else {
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
                    }
                    Text(formatMs(durationMs), color = Color.White, fontSize = 12.sp)
                }

                if (isTelevision) Spacer(Modifier.height(12.dp))

                // D-Pad & Touch Action Deck
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    HybridPillButton(
                        text = if (isPlaying) "⏸ Pause" else "▶ Play",
                        isPrimary = true,
                        modifier = Modifier.focusRequester(playBtnFocus),
                        onClick = {
                            wakeHud()
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        }
                    )

                    HybridPillButton(
                        text = "⏪ -10s",
                        onClick = { seekRelative(-10_000L) }
                    )

                    HybridPillButton(
                        text = "+15s ⏩",
                        onClick = { seekRelative(15_000L) }
                    )

                    HybridPillButton(
                        text = "+60s ⏭",
                        onClick = { seekRelative(60_000L) }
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
                        text = syncLabelText,
                        isSelected = openMenu == "sync" || subtitleDelayMs != 0L,
                        onClick = {
                            wakeHud()
                            openMenu = if (openMenu == "sync") null else "sync"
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
                                activeEntry = next.copy(resumePositionMs = 0L)
                            }
                        )
                    }
                }
            }
        }

        // 4. Modal Popovers (Audio, Subtitles, Live Subtitle Sync & Subtitle Appearance)
        if (openMenu != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(min = 310.dp, max = 400.dp)
                    .heightIn(max = 360.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF7181820))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(18.dp)
            ) {
                when (openMenu) {
                    "audio" -> {
                        Column {
                            Text("Select Audio Track", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(12.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(audioTracks) { idx, track ->
                                    HybridPillButton(
                                        text = track.label,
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

                    "subs" -> {
                        Column {
                            Text("Select Subtitles", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(12.dp))
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    HybridPillButton(
                                        text = "Off",
                                        isSelected = selectedSubIdx == -1,
                                        modifier = Modifier.fillMaxWidth().focusRequester(menuFirstItemFocus),
                                        onClick = {
                                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                .buildUpon()
                                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                                .build()
                                            selectedSubIdx = -1
                                            openMenu = null
                                            if (isTelevision) runCatching { playBtnFocus.requestFocus() }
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
                                            if (isTelevision) runCatching { playBtnFocus.requestFocus() }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    "sync" -> {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Subtitle Timing Sync (${syncSign}${"%.1f".format(subtitleDelayMs / 1000.0)}s)",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "Negative (-) shows subtitles earlier • Positive (+) delays subtitles",
                                color = Color(0xFFA1A1AA),
                                fontSize = 12.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HybridPillButton(
                                    text = "-0.5s",
                                    modifier = Modifier.focusRequester(menuFirstItemFocus),
                                    onClick = { adjustSubtitleDelay(-500L) }
                                )
                                HybridPillButton(
                                    text = "-0.1s",
                                    onClick = { adjustSubtitleDelay(-100L) }
                                )
                                HybridPillButton(
                                    text = "Reset 0s",
                                    isSelected = subtitleDelayMs == 0L,
                                    onClick = { adjustSubtitleDelay(0L, reset = true) }
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                HybridPillButton(
                                    text = "+0.1s",
                                    onClick = { adjustSubtitleDelay(100L) }
                                )
                                HybridPillButton(
                                    text = "+0.5s",
                                    onClick = { adjustSubtitleDelay(500L) }
                                )
                            }
                            HybridPillButton(
                                text = "Done",
                                isPrimary = true,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    openMenu = null
                                    if (isTelevision) runCatching { playBtnFocus.requestFocus() }
                                }
                            )
                        }
                    }

                    "style" -> {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Subtitle Size & Color", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("S" to 16f, "M" to 22f, "L" to 28f, "XL" to 34f).forEachIndexed { i, (lbl, spVal) ->
                                    HybridPillButton(
                                        text = lbl,
                                        isSelected = subSizeSp == spVal,
                                        modifier = if (i == 0) Modifier.focusRequester(menuFirstItemFocus) else Modifier,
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
