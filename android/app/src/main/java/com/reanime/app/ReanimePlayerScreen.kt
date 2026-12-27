package com.reanime.app

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.reanime_core.EpisodeProgress
import uniffi.reanime_core.ReanimeClient
import kotlin.math.roundToInt

private fun formatTimeMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

@OptIn(UnstableApi::class)
@Composable
fun ReanimePlayerScreen(
    url: String,
    title: String,
    animeId: String,
    episodeNumber: UInt,
    client: ReanimeClient?,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    var showControls by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var isSeeking by remember { mutableStateOf(false) }
    var seekSliderValue by remember { mutableFloatStateOf(0f) }

    val speeds = remember { listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f) }
    var speedIndex by remember { mutableIntStateOf(2) }
    val resizeModes = remember {
        listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "Fit",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "Fill",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Zoom"
        )
    }
    var resizeIndex by remember { mutableIntStateOf(0) }

    var hudText by remember { mutableStateOf<String?>(null) }
    var showTracksDialog by remember { mutableStateOf(false) }
    var resumeApplied by remember { mutableStateOf(false) }

    val player = remember(url) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            prepare()
            playWhenReady = true
        }
    }

    // Apply fullscreen immersive mode + orientation
    LaunchedEffect(isLandscape) {
        activity?.let { act ->
            act.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (isLandscape) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Resume saved progress from Rust SQLite
    LaunchedEffect(player, client, animeId, episodeNumber) {
        if (resumeApplied || client == null) return@LaunchedEffect
        try {
            val saved = withContext(Dispatchers.IO) {
                client.getProgress(animeId, episodeNumber)
            }
            if (saved != null && !saved.completed && saved.positionSecs > 5u) {
                player.seekTo(saved.positionSecs.toLong() * 1000L)
                hudText = "Resumed at ${formatTimeMs(saved.positionSecs.toLong() * 1000L)}"
            }
        } catch (_: Throwable) {
        } finally {
            resumeApplied = true
        }
    }

    // Player listener
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = (state == Player.STATE_BUFFERING)
                if (state == Player.STATE_READY) {
                    durationMs = player.duration.coerceAtLeast(0L)
                    errorMsg = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                errorMsg = error.localizedMessage ?: "Playback failed"
            }
        }
        player.addListener(listener)
        onDispose {
            // Save final progress before releasing
            val posSec = (player.currentPosition.coerceAtLeast(0L) / 1000L).toUInt()
            val durSec = (player.duration.coerceAtLeast(0L) / 1000L).toUInt()
            val completed = durSec > 0u && posSec.toFloat() / durSec.toFloat() >= 0.90f
            if (client != null && posSec > 0u) {
                scope.launch(Dispatchers.IO) {
                    try {
                        client.saveProgress(
                            EpisodeProgress(
                                animeId = animeId,
                                episodeNumber = episodeNumber,
                                positionSecs = posSec,
                                durationSecs = durSec,
                                completed = completed,
                                updatedAt = System.currentTimeMillis() / 1000L
                            )
                        )
                    } catch (_: Throwable) {}
                }
            }
            player.removeListener(listener)
            player.release()
            activity?.let { act ->
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Pause automatically when app goes to background
    DisposableEffect(lifecycleOwner, player) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // Poll playback position & persist progress every 5 seconds
    LaunchedEffect(player) {
        var ticks = 0
        while (true) {
            if (!isSeeking) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                durationMs = player.duration.coerceAtLeast(0L)
                seekSliderValue = if (durationMs > 0L) {
                    (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f
            }
            ticks++
            if (ticks % 10 == 0 && client != null && player.isPlaying) {
                val posSec = (player.currentPosition.coerceAtLeast(0L) / 1000L).toUInt()
                val durSec = (player.duration.coerceAtLeast(0L) / 1000L).toUInt()
                val completed = durSec > 0u && posSec.toFloat() / durSec.toFloat() >= 0.90f
                if (posSec > 0u) {
                    withContext(Dispatchers.IO) {
                        try {
                            client.saveProgress(
                                EpisodeProgress(
                                    animeId = animeId,
                                    episodeNumber = episodeNumber,
                                    positionSecs = posSec,
                                    durationSecs = durSec,
                                    completed = completed,
                                    updatedAt = System.currentTimeMillis() / 1000L
                                )
                            )
                        } catch (_: Throwable) {}
                    }
                }
            }
            delay(500L)
        }
    }

    // Auto-hide controls & transient HUD
    LaunchedEffect(showControls, isPlaying, isLocked) {
        if (showControls && isPlaying && !isLocked && !showTracksDialog) {
            delay(3500L)
            showControls = false
        }
    }
    LaunchedEffect(hudText) {
        if (hudText != null) {
            delay(1200L)
            hudText = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(isLocked) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { offset ->
                        if (isLocked) return@detectTapGestures
                        if (offset.x < size.width / 2f) {
                            player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                            hudText = "-10s"
                        } else {
                            val maxDur = player.duration.coerceAtLeast(0L)
                            val target = player.currentPosition + 10_000L
                            player.seekTo(if (maxDur > 0L) target.coerceAtMost(maxDur) else target)
                            hudText = "+10s"
                        }
                    }
                )
            }
            .pointerInput(isLocked) {
                detectVerticalDragGestures { change, dragAmount ->
                    if (isLocked) return@detectVerticalDragGestures
                    change.consume()
                    val delta = -dragAmount / size.height.coerceAtLeast(1)
                    if (change.position.x < size.width / 2f) {
                        // Brightness
                        activity?.let { act ->
                            val lp = act.window.attributes
                            val current = if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness
                            val next = (current + delta).coerceIn(0.05f, 1.0f)
                            lp.screenBrightness = next
                            act.window.attributes = lp
                            hudText = "Brightness ${(next * 100).roundToInt()}%"
                        }
                    } else {
                        // Volume
                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val step = if (delta > 0.03f) 1 else if (delta < -0.03f) -1 else 0
                        if (step != 0) {
                            val next = (curVol + step).coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                            val pct = if (maxVol > 0) (next * 100 / maxVol) else 0
                            hudText = "Volume $pct%"
                        }
                    }
                }
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    this.player = player
                    resizeMode = resizeModes[resizeIndex].first
                }
            },
            update = { view ->
                view.resizeMode = resizeModes[resizeIndex].first
            },
            modifier = Modifier.fillMaxSize()
        )

        if (isBuffering && errorMsg == null) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        if (hudText != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 72.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(hudText!!, color = Color.White, style = MaterialTheme.typography.titleSmall)
            }
        }

        if (errorMsg != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xCC111111), RoundedCornerShape(12.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Playback Error", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(errorMsg!!, color = Color(0xFFCCCCCC), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        errorMsg = null
                        player.prepare()
                        player.playWhenReady = true
                    }) { Text("Retry") }
                    OutlinedButton(onClick = onClose) { Text("Back") }
                }
            }
        }

        if (showControls && errorMsg == null) {
            if (isLocked) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(16.dp)
                ) {
                    Button(onClick = { isLocked = false }) { Text("Unlock") }
                }
            } else {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Color(0x88000000))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onClose) { Text("Back", color = Color.White) }
                    Text(
                        text = "$title  •  Ep $episodeNumber",
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    TextButton(onClick = { isLocked = true }) { Text("Lock", color = Color.White) }
                    TextButton(onClick = { isLandscape = !isLandscape }) {
                        Text(if (isLandscape) "Portrait" else "Full", color = Color.White)
                    }
                }

                // Center transport controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(onClick = {
                        player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                    }) { Text("-10s") }
                    Button(
                        onClick = { if (player.isPlaying) player.pause() else player.play() },
                        modifier = Modifier.size(width = 96.dp, height = 52.dp)
                    ) { Text(if (isPlaying) "Pause" else "Play") }
                    Button(onClick = {
                        val maxDur = player.duration.coerceAtLeast(0L)
                        val target = player.currentPosition + 10_000L
                        player.seekTo(if (maxDur > 0L) target.coerceAtMost(maxDur) else target)
                    }) { Text("+10s") }
                }

                // Bottom bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Color(0x99000000))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            formatTimeMs(positionMs),
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Slider(
                            value = seekSliderValue,
                            onValueChange = {
                                isSeeking = true
                                seekSliderValue = it
                                if (durationMs > 0L) positionMs = (it * durationMs).toLong()
                            },
                            onValueChangeFinished = {
                                if (durationMs > 0L) {
                                    player.seekTo((seekSliderValue * durationMs).toLong())
                                }
                                isSeeking = false
                            },
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            formatTimeMs(durationMs),
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = {
                            val maxDur = player.duration.coerceAtLeast(0L)
                            val target = player.currentPosition + 85_000L
                            player.seekTo(if (maxDur > 0L) target.coerceAtMost(maxDur) else target)
                            hudText = "Skip +85s"
                        }) { Text("Skip OP", color = Color.White) }

                        TextButton(onClick = {
                            speedIndex = (speedIndex + 1) % speeds.size
                            val spd = speeds[speedIndex]
                            player.playbackParameters = PlaybackParameters(spd)
                            hudText = "Speed ${spd}x"
                        }) { Text("${speeds[speedIndex]}x", color = Color.White) }

                        TextButton(onClick = {
                            resizeIndex = (resizeIndex + 1) % resizeModes.size
                            hudText = resizeModes[resizeIndex].second
                        }) { Text(resizeModes[resizeIndex].second, color = Color.White) }

                        TextButton(onClick = { showTracksDialog = true }) {
                            Text("Tracks", color = Color.White)
                        }
                    }
                }
            }
        }
    }

    if (showTracksDialog) {
        TrackSelectorDialog(
            player = player,
            onDismiss = { showTracksDialog = false }
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TrackSelectorDialog(
    player: ExoPlayer,
    onDismiss: () -> Unit
) {
    val groups = player.currentTracks.groups
    val audioGroups = groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    val textGroups = groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val videoGroups = groups.filter { it.type == C.TRACK_TYPE_VIDEO }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quality / Audio / Subtitles") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Video Quality", style = MaterialTheme.typography.titleSmall)
                videoGroups.forEach { g ->
                    for (i in 0 until g.length) {
                        val f = g.getTrackFormat(i)
                        val label = if (f.height > 0) "${f.height}p" else "Auto/Stream $i"
                        TextButton(onClick = {
                            player.trackSelectionParameters = player.trackSelectionParameters
                                .buildUpon()
                                .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                                .build()
                            onDismiss()
                        }) { Text(if (g.isTrackSelected(i)) "✓ $label" else label) }
                    }
                }
                if (videoGroups.isEmpty()) Text("Auto (single stream)", style = MaterialTheme.typography.bodySmall)

                Text("Audio", style = MaterialTheme.typography.titleSmall)
                audioGroups.forEach { g ->
                    for (i in 0 until g.length) {
                        val f = g.getTrackFormat(i)
                        val label = f.language ?: "Audio $i"
                        TextButton(onClick = {
                            player.trackSelectionParameters = player.trackSelectionParameters
                                .buildUpon()
                                .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                                .build()
                            onDismiss()
                        }) { Text(if (g.isTrackSelected(i)) "✓ $label" else label) }
                    }
                }

                Text("Subtitles", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = {
                    player.trackSelectionParameters = player.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                    onDismiss()
                }) { Text("Off") }
                textGroups.forEach { g ->
                    for (i in 0 until g.length) {
                        val f = g.getTrackFormat(i)
                        val label = f.language ?: f.label ?: "Sub $i"
                        TextButton(onClick = {
                            player.trackSelectionParameters = player.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
                                .build()
                            onDismiss()
                        }) { Text(if (g.isTrackSelected(i)) "✓ $label" else label) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
