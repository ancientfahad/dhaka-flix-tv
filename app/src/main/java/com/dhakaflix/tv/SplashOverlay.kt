package com.dhakaflix.tv

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

private fun playCinemaIntroChime() {
    runCatching {
        val sampleRate = 44100
        val durationSec = 1.15
        val numSamples = (sampleRate * durationSec).toInt()
        val pcm = ShortArray(numSamples)

        // Warm cinematic fifth + octave swell (D2 = 73.42 Hz, A2 = 110 Hz, D3 = 146.83 Hz)
        val freqs = doubleArrayOf(73.42, 110.0, 146.83)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate.toDouble()
            val attack = (t / 0.08).coerceIn(0.0, 1.0)
            val release = exp(-2.4 * t)
            val env = attack * release
            var sample = 0.0
            for (f in freqs) {
                sample += sin(2.0 * PI * f * t) * 0.34
            }
            // Subtle rising shimmer harmonic after 0.25s
            if (t > 0.25) {
                val shimmerEnv = ((t - 0.25) / 0.2).coerceIn(0.0, 1.0) * exp(-3.2 * (t - 0.25))
                sample += sin(2.0 * PI * 293.66 * t) * 0.14 * shimmerEnv
            }
            pcm[i] = (sample * env * Short.MAX_VALUE * 0.55).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        track.write(pcm, 0, pcm.size)
        track.play()
        Thread.sleep(1250L)
        track.stop()
        track.release()
    }
}

@Composable
fun SplashOverlay(onFinished: () -> Unit) {
    val scope = rememberCoroutineScope()
    val logoScale = remember { Animatable(0.72f) }
    val logoAlpha = remember { Animatable(0f) }
    val barProgress = remember { Animatable(0f) }
    var dismissed by remember { mutableStateOf(false) }

    fun finishOnce() {
        if (!dismissed) {
            dismissed = true
            onFinished()
        }
    }

    LaunchedEffect(Unit) {
        scope.launch(Dispatchers.IO) { playCinemaIntroChime() }
        launch {
            logoAlpha.animateTo(1f, animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing))
        }
        launch {
            logoScale.animateTo(1.06f, animationSpec = tween(durationMillis = 1250, easing = FastOutSlowInEasing))
        }
        launch {
            barProgress.animateTo(1f, animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing))
        }
        delay(1450L)
        finishOnce()
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF28060A), Color(0xFF0C0C0F), Color(0xFF070709))
                )
            )
            .focusable()
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) {
                    finishOnce()
                    true
                } else false
            }
            .clickable { finishOnce() }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .scale(logoScale.value)
                .alpha(logoAlpha.value)
        ) {
            // Emblem Mark
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(listOf(Color(0xFFE50914), Color(0xFF8F040C)))
                        )
                ) {
                    Text(
                        text = "▶",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                Text(
                    text = "MOJAFLIXTIME",
                    color = Color(0xFFE50914),
                    fontSize = 42.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 4.sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(14.dp))

            // Crimson Sweep Line
            Box(
                modifier = Modifier
                    .width(210.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0x26FFFFFF))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(barProgress.value.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(Brush.horizontalGradient(listOf(Color(0xFFE50914), Color(0xFFFF4D57))))
                )
            }
        }
    }
}
