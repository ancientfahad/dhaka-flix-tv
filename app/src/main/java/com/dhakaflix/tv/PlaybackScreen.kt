package com.dhakaflix.tv

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

data class VlcTrackItem(val id: Int, val name: String)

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
    var viewsAttached by remember { mutableStateOf(false) }

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(initialVideo.resumePositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableLongStateOf(0L) }

    var hudVisible by remember { mutableStateOf(true) }
    var stageHasFocus by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var openMenu by remember { mutableStateOf<String?>(null) }
    var subtitleDelayMs by remember { mutableLongStateOf(0L) }

    var audioTracks by remember { mutableStateOf<List<VlcTrackItem>>(emptyList()) }
    var subTracks by remember { mutableStateOf<List<VlcTrackItem>>(emptyList()) }
    var selectedAudioId by remember { mutableIntStateOf(-1) }
    var selectedSubId by remember { mutableIntStateOf(-1) }

    val libVlc = remember {
        LibVLC(
            context,
            arrayListOf(
                "--network-caching=1500",
                "--http-reconnect",
                "--no-drop-late-frames",
                "--no-skip-frames"
            )
        )
    }

    val mediaPlayer = remember { MediaPlayer(libVlc) }

    fun wakeHud(focusControlsOnTv: Boolean = false) {
        hudVisible = true
        lastInteraction = System.currentTimeMillis()
        if (focusControlsOnTv && isTelevision) {
            runCatching { playBtnFocus.requestFocus() }
        }
    }

    fun refreshTracks() {
        audioTracks = mediaPlayer.audioTracks
            ?.map { VlcTrackItem(it.id, it.name ?: "Audio ${it.id}") }
            .orEmpty()
        selectedAudioId = mediaPlayer.audioTrack

        subTracks = mediaPlayer.spuTracks
            ?.map { VlcTrackItem(it.id, it.name ?: "Subtitle ${it.id}") }
            .orEmpty()
        selectedSubId = mediaPlayer.spuTrack
    }

    fun saveCurrentProgress() {
        val pos = mediaPlayer.time.coerceAtLeast(0L)
        val dur = mediaPlayer.length.coerceAtLeast(0L)
        repo.saveProgress(activeEntry, pos, dur)
    }

    fun seekToMs(targetMs: Long) {
        wakeHud()
        val dur = mediaPlayer.length.let { if (it > 0L) it else durationMs }
        val clamped = if (dur > 0L) targetMs.coerceIn(0L, dur) else targetMs.coerceAtLeast(0L)
        positionMs = clamped
        scrubPreviewMs = clamped
        mediaPlayer.time = clamped
    }

    fun seekRelative(deltaMs: Long) {
        val cur = if (isScrubbing) scrubPreviewMs else mediaPlayer.time.coerceAtLeast(positionMs)
        seekToMs(cur + deltaMs)
    }

    fun openExternalVlc() {
        saveCurrentProgress()
        mediaPlayer.pause()
        val uri = Uri.parse(activeEntry.url)
        val vlcIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndTypeAndNormalize(uri, "video/*")
            setPackage("org.videolan.vlc")
            putExtra("title", activeEntry.title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(vlcIntent) }
            .onFailure {
                Toast.makeText(context, "VLC app not installed", Toast.LENGTH_SHORT).show()
            }
    }

    fun startMedia(entry: MediaEntry) {
        isBuffering = true
        subtitleDelayMs = 0L
        val media = Media(libVlc, Uri.parse(entry.url)).apply {
            setHWDecoderEnabled(true, false)
            addOption(":network-caching=1500")
            addOption(":http-reconnect")
        }
        mediaPlayer.media = media
        media.release()
        mediaPlayer.play()

        for (sf in externalSubs) {
            runCatching {
                mediaPlayer.addSlave(IMedia.Slave.Type.Subtitle, Uri.parse(sf.url), false)
            }
        }
    }

    DisposableEffect(mediaPlayer) {
        mediaPlayer.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    isPlaying = true
                    isBuffering = false
                    val len = mediaPlayer.length
                    if (len > 0L) durationMs = len
                    if (activeEntry.resumePositionMs > 5_000L && mediaPlayer.time < 3_000L) {
                        mediaPlayer.time = activeEntry.resumePositionMs
                    }
                    refreshTracks()
                }
                MediaPlayer.Event.Paused -> {
                    isPlaying = false
                }
                MediaPlayer.Event.Buffering -> {
                    isBuffering = event.buffering < 99f
                }
                MediaPlayer.Event.TimeChanged -> {
                    if (!isScrubbing) {
                        positionMs = event.timeChanged.coerceAtLeast(0L)
                    }
                    val len = mediaPlayer.length
                    if (len > 0L) durationMs = len
                }
                MediaPlayer.Event.EndReached -> {
                    if (currentIdx < playlist.size - 1) {
                        val next = playlist[currentIdx + 1]
                        currentIdx += 1
                        activeEntry = next.copy(resumePositionMs = 0L)
                    }
                }
            }
        }
        onDispose {
            saveCurrentProgress()
            mediaPlayer.setEventListener(null)
            mediaPlayer.stop()
            mediaPlayer.detachViews()
            mediaPlayer.release()
            libVlc.release()
        }
    }

    DisposableEffect(lifecycleOwner, mediaPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                saveCurrentProgress()
                mediaPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(activeEntry.url, currentIdx, viewsAttached) {
        if (!viewsAttached) return@LaunchedEffect
        startMedia(activeEntry)
        delay(150)
        runCatching { stageFocus.requestFocus() }
    }

    LaunchedEffect(openMenu) {
        if (openMenu != null) {
            refreshTracks()
            if (isTelevision) {
                delay(120)
                runCatching { menuFirstItemFocus.requestFocus() }
            }
        }
    }

    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            delay(500)
            tick++
            if (isPlaying && positionMs > 5_000L && tick % 10 == 0) {
                saveCurrentProgress()
            }
            if (hudVisible && isPlaying && !isScrubbing && openMenu == null &&
                System.currentTimeMillis() - lastInteraction > 5000L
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
                mediaPlayer.pause()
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
                VLCVideoLayout(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    mediaPlayer.attachViews(this, null, true, false)
                    viewsAttached = true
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
                            if (mediaPlayer.isPlaying) mediaPlayer.pause() else mediaPlayer.play()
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
                    Text(
                        text = if (isTelevision) "◄ / ► Seek 10s/15s  •  OK Play/Pause  •  ▼ Controls" else "Drag timeline or tap -10s / +15s",
                        color = Color(0xFFD4D4DC),
                        fontSize = 12.sp
                    )
                }
                CinemaActionButton(
                    text = "Exit",
                    icon = Icons.Rounded.Close,
                    onClick = {
                        saveCurrentProgress()
                        mediaPlayer.pause()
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
            ) {
                val displayPos = if (isScrubbing) scrubPreviewMs else positionMs
                val sliderMax = if (durationMs > 0L) durationMs.toFloat() else 1f
                val sliderVal = if (durationMs > 0L) displayPos.toFloat().coerceIn(0f, sliderMax) else 0f

                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(formatMs(displayPos), color = Color.White, fontSize = 12.sp)

                    Slider(
                        value = sliderVal,
                        valueRange = 0f..sliderMax,
                        onValueChange = { newVal ->
                            wakeHud()
                            if (durationMs > 0L) {
                                isScrubbing = true
                                scrubPreviewMs = newVal.toLong()
                            }
                        },
                        onValueChangeFinished = {
                            if (durationMs > 0L) {
                                val target = scrubPreviewMs
                                isScrubbing = false
                                seekToMs(target)
                            } else {
                                isScrubbing = false
                            }
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFE50914),
                            activeTrackColor = Color(0xFFE50914),
                            inactiveTrackColor = Color(0x44FFFFFF)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp)
                            .onKeyEvent { event ->
                                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false
                                when (event.nativeKeyEvent.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_LEFT -> { seekRelative(-10_000L); true }
                                    KeyEvent.KEYCODE_DPAD_RIGHT -> { seekRelative(15_000L); true }
                                    else -> false
                                }
                            }
                    )

                    Text(formatMs(durationMs), color = Color.White, fontSize = 12.sp)
                }

                if (isTelevision) Spacer(Modifier.height(10.dp))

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
                            if (mediaPlayer.isPlaying) mediaPlayer.pause() else mediaPlayer.play()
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
                        isSelected = openMenu == "cc",
                        onClick = {
                            wakeHud()
                            openMenu = if (openMenu == "cc") null else "cc"
                        }
                    )
                    CinemaActionButton(
                        text = "External VLC",
                        icon = Icons.Rounded.OpenInNew,
                        onClick = { openExternalVlc() }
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

        if (openMenu != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(min = 320.dp, max = 420.dp)
                    .heightIn(max = 380.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF8181820))
                    .padding(18.dp)
            ) {
                when (openMenu) {
                    "audio" -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Audio Track", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(audioTracks, key = { _, it -> it.id }) { idx, track ->
                                    CinemaActionButton(
                                        text = track.name,
                                        icon = Icons.Rounded.VolumeUp,
                                        isSelected = track.id == selectedAudioId,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .then(if (idx == 0) Modifier.focusRequester(menuFirstItemFocus) else Modifier),
                                        onClick = {
                                            mediaPlayer.audioTrack = track.id
                                            selectedAudioId = track.id
                                            openMenu = null
                                            if (isTelevision) runCatching { playBtnFocus.requestFocus() }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    "cc" -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Subtitles & Sync", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CinemaActionButton(
                                    text = "-0.5s",
                                    modifier = Modifier.focusRequester(menuFirstItemFocus),
                                    onClick = {
                                        subtitleDelayMs -= 500L
                                        mediaPlayer.spuDelay = subtitleDelayMs * 1000L
                                    }
                                )
                                CinemaActionButton(text = "0s", isSelected = subtitleDelayMs == 0L, onClick = {
                                    subtitleDelayMs = 0L
                                    mediaPlayer.spuDelay = 0L
                                })
                                CinemaActionButton(text = "+0.5s", onClick = {
                                    subtitleDelayMs += 500L
                                    mediaPlayer.spuDelay = subtitleDelayMs * 1000L
                                })
                            }
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(subTracks, key = { _, it -> it.id }) { _, track ->
                                    CinemaActionButton(
                                        text = track.name,
                                        icon = Icons.Rounded.Subtitles,
                                        isSelected = track.id == selectedSubId,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            mediaPlayer.spuTrack = track.id
                                            selectedSubId = track.id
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
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return "%d:%02d:%02d".format(h, m, s)
}
