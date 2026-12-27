package com.karaoketv.app.ui.screens

import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.karaoketv.app.data.model.LyricLine
import com.karaoketv.app.data.remote.LyricDisplayMode
import com.karaoketv.app.ui.TvUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun NowPlayingScreen(
    state: TvUiState,
    positionMsFlow: StateFlow<Long>,
    onControl: (String, Float?) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    onSelectLyricMode: (LyricDisplayMode) -> Unit,
    onBackToHome: () -> Unit
) {
    val song = state.currentSong
    val nextSong = state.queue.firstOrNull()
    val context = LocalContext.current
    val imageLoader = remember(context) { ImageLoader(context) }
    val fullScrollState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val screenFocusRequester = remember { FocusRequester() }

    var dominantColor by remember { mutableStateOf(Color(0xFF1E1B4B)) }
    var vibrantColor by remember { mutableStateOf(Color(0xFF312E81)) }

    var showOverlay by remember { mutableStateOf(false) }
    var overlayTick by remember { mutableIntStateOf(0) }

    // Return D-Pad focus to root screen whenever overlay closes so OK/Up/Down never get lost
    LaunchedEffect(showOverlay) {
        if (!showOverlay) {
            try {
                screenFocusRequester.requestFocus()
            } catch (_: Exception) {
            }
        }
    }

    // Back button closes overlay first, or returns to Home
    BackHandler {
        if (showOverlay) {
            showOverlay = false
        } else {
            onBackToHome()
        }
    }

    // Auto-hide control overlay after 5 seconds
    LaunchedEffect(showOverlay, overlayTick) {
        if (showOverlay) {
            delay(5000)
            showOverlay = false
        }
    }

    // Extract Palette colors from YouTube thumbnail for Dynamic Color Mesh
    LaunchedEffect(song?.thumbnailUrl) {
        val url = song?.thumbnailUrl
        if (url.isNullOrBlank()) return@LaunchedEffect
        try {
            val req = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .build()
            val result = imageLoader.execute(req)
            if (result is SuccessResult) {
                val bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                if (bitmap != null) {
                    val palette = Palette.from(bitmap).generate()
                    dominantColor = Color(palette.getDominantColor(0xFF1E1B4B.toInt()))
                    vibrantColor = Color(palette.getVibrantColor(0xFF312E81.toInt()))
                }
            }
        } catch (_: Exception) {
        }
    }

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF05070E))
            .focusRequester(screenFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    val code = keyEvent.nativeKeyEvent.keyCode
                    if (showOverlay) {
                        // Reset 5s auto-hide timer on every D-Pad interaction inside overlay
                        if (code == KeyEvent.KEYCODE_DPAD_LEFT ||
                            code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                            code == KeyEvent.KEYCODE_DPAD_UP ||
                            code == KeyEvent.KEYCODE_DPAD_DOWN ||
                            code == KeyEvent.KEYCODE_DPAD_CENTER ||
                            code == KeyEvent.KEYCODE_ENTER
                        ) {
                            overlayTick++
                        }
                        return@onPreviewKeyEvent false
                    }

                    // Overlay is closed:
                    // - Full Scroll mode: Up/Down smoothly scrolls lyrics without opening overlay
                    // - Sweep / Sync mode: Up/Down/OK opens overlay
                    if (state.lyricMode == LyricDisplayMode.FULL_SCROLL) {
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                coroutineScope.launch { fullScrollState.animateScrollBy(-180f) }
                                return@onPreviewKeyEvent true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                coroutineScope.launch { fullScrollState.animateScrollBy(180f) }
                                return@onPreviewKeyEvent true
                            }
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER -> {
                                showOverlay = true
                                overlayTick++
                                return@onPreviewKeyEvent true
                            }
                        }
                    } else {
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_CENTER,
                            KeyEvent.KEYCODE_ENTER,
                            KeyEvent.KEYCODE_DPAD_UP,
                            KeyEvent.KEYCODE_DPAD_DOWN -> {
                                showOverlay = true
                                overlayTick++
                                return@onPreviewKeyEvent true
                            }
                        }
                    }
                }
                false
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                showOverlay = !showOverlay
                if (showOverlay) overlayTick++
            }
    ) {
        // 1. Blurred Thumbnail + Dynamic Color Mesh Background (NO YouTube video clip)
        if (!song?.thumbnailUrl.isNullOrBlank()) {
            val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier
                    .fillMaxSize()
                    .blur(44.dp)
                    .alpha(0.45f)
            } else {
                Modifier
                    .fillMaxSize()
                    .alpha(0.28f)
            }
            AsyncImage(
                model = song?.thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = blurModifier
            )
        }

        // Dynamic Color Mesh overlay + ~60% dark scrim
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            dominantColor.copy(alpha = 0.50f),
                            vibrantColor.copy(alpha = 0.35f),
                            Color(0xFF020617).copy(alpha = 0.85f)
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.58f))
        )

        // 2. Top-Left Badge (HD AI / Instant Fallback + Lyric Source + Background AI Progress)
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(28.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isHdAi = song?.isCached == true
            Text(
                text = if (isHdAi) "HD AI" else "Instant Fallback",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (isHdAi) Color(0xFF059669) else Color(0xFFD97706))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )

            val (lyricBadgeText, lyricBadgeColor) = when (state.lyricsSource.lowercase()) {
                "lrclib" -> "LRCLIB" to Color(0xFF0284C7)
                "faster-whisper" -> "Whisper AI" to Color(0xFF7C3AED)
                else -> "Tidak Ada Lirik" to Color(0xFF475569)
            }
            Text(
                text = lyricBadgeText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(lyricBadgeColor.copy(alpha = 0.85f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )

            val job = song?.videoId?.let { state.aiJobs[it] }
            if (job != null && !isHdAi) {
                Text(
                    text = "${job.message} (${job.progress}%)",
                    fontSize = 12.sp,
                    color = Color(0xFFE2E8F0),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // 3. Center Lyrics Area (~70% screen) - isolated from root recomposition
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth(0.84f)
                .fillMaxHeight(0.68f),
            contentAlignment = Alignment.Center
        ) {
            KaraokeLyricsArea(
                lyrics = state.lyrics,
                positionMsFlow = positionMsFlow,
                lyricOffsetMs = state.lyricOffsetMs,
                lyricMode = state.lyricMode,
                fullScrollState = fullScrollState,
                songTitle = song?.title ?: ""
            )
        }

        // 4. Bottom-Left Song Metadata
        if (song != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 28.dp, bottom = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (song.thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = song.thumbnailUrl,
                        contentDescription = song.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
                Column {
                    Text(
                        text = song.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist,
                        fontSize = 13.sp,
                        color = Color(0xFFCBD5E1),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 5. Bottom-Right Next Song
        Text(
            text = "Selanjutnya: ${nextSong?.title ?: "Belum ada antrean"}",
            fontSize = 14.sp,
            color = Color(0xFFCBD5E1),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 28.dp, bottom = 32.dp)
        )

        // 6. Subtle Audio Visualizer at very bottom edge
        SubtleBottomVisualizer(
            isPlaying = state.playback.isPlaying,
            accentColor = vibrantColor,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(22.dp)
        )

        // 7. Auto-Hide Control Overlay with subtle dimmed backdrop
        AnimatedVisibility(
            visible = showOverlay,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(250)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showOverlay = false }
                )

                Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                    ControlOverlayBar(
                        isPlaying = state.playback.isPlaying,
                        positionMsFlow = positionMsFlow,
                        durationMs = state.durationMs,
                        pitch = state.playback.pitchSemitones,
                        vocalVolume = state.playback.vocalGuideVolume,
                        lyricOffsetMs = state.lyricOffsetMs,
                        lyricMode = state.lyricMode,
                        onAction = { action, value ->
                            overlayTick++
                            onControl(action, value)
                        },
                        onSeekTo = { targetMs ->
                            overlayTick++
                            onControl("seek", targetMs.toFloat())
                        },
                        onSeekRelative = { deltaMs ->
                            overlayTick++
                            onSeekRelative(deltaMs)
                        },
                        onAdjustLyricOffset = { deltaMs ->
                            overlayTick++
                            onAdjustLyricOffset(deltaMs)
                        },
                        onResetLyricOffset = {
                            overlayTick++
                            onResetLyricOffset()
                        },
                        onSelectLyricMode = { mode ->
                            overlayTick++
                            onSelectLyricMode(mode)
                        },
                        onBackHome = onBackToHome
                    )
                }
            }
        }
    }
}

@Composable
private fun KaraokeLyricsArea(
    lyrics: List<LyricLine>,
    positionMsFlow: StateFlow<Long>,
    lyricOffsetMs: Long,
    lyricMode: LyricDisplayMode,
    fullScrollState: LazyListState,
    songTitle: String
) {
    if (lyrics.isEmpty()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = songTitle,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Lirik tersinkron tidak tersedia",
                fontSize = 20.sp,
                color = Color.White.copy(alpha = 0.5f),
                textAlign = TextAlign.Center
            )
        }
        return
    }

    if (lyricMode == LyricDisplayMode.FULL_SCROLL) {
        LazyColumn(
            state = fullScrollState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            itemsIndexed(lyrics) { _, line ->
                Text(
                    text = line.text,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.92f),
                    textAlign = TextAlign.Center,
                    lineHeight = 36.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        return
    }

    SyncedLyricsContent(
        lyrics = lyrics,
        positionMsFlow = positionMsFlow,
        lyricOffsetMs = lyricOffsetMs,
        lyricMode = lyricMode
    )
}

@Composable
private fun SyncedLyricsContent(
    lyrics: List<LyricLine>,
    positionMsFlow: StateFlow<Long>,
    lyricOffsetMs: Long,
    lyricMode: LyricDisplayMode
) {
    val rawPositionMs by positionMsFlow.collectAsStateWithLifecycle()
    val currentPositionMs = (rawPositionMs + lyricOffsetMs).coerceAtLeast(0L)

    val activeIndex = remember(lyrics, currentPositionMs) {
        var idx = -1
        for (i in lyrics.indices) {
            if (currentPositionMs >= lyrics[i].startMs) {
                idx = i
            } else {
                break
            }
        }
        idx.coerceAtLeast(0)
    }

    val startIdx = (activeIndex - 1).coerceAtLeast(0)
    val endIdx = (startIdx + 3).coerceAtMost(lyrics.lastIndex)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        for (i in startIdx..endIdx) {
            val line = lyrics[i]
            val isActive = (i == activeIndex) && (currentPositionMs >= line.startMs)
            val scale by animateFloatAsState(
                targetValue = if (isActive) 1.07f else 0.96f,
                animationSpec = tween(220),
                label = "lyricScale"
            )

            if (isActive && lyricMode == LyricDisplayMode.SWEEP) {
                val duration = (line.endMs - line.startMs).coerceAtLeast(400)
                val progress = ((currentPositionMs - line.startMs).toFloat() / duration.toFloat())
                    .coerceIn(0.02f, 1.0f)

                val sweepBrush = Brush.horizontalGradient(
                    0.0f to Color(0xFF38BDF8),
                    progress to Color(0xFF7DD3FC),
                    (progress + 0.04f).coerceAtMost(1.0f) to Color.White,
                    1.0f to Color.White.copy(alpha = 0.72f)
                )

                Text(
                    text = line.text,
                    style = TextStyle(
                        brush = sweepBrush,
                        fontSize = 42.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        lineHeight = 50.sp
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .scale(scale)
                )
            } else if (isActive) {
                // SYNC mode: enlarged bright white without horizontal sweep animation
                Text(
                    text = line.text,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    lineHeight = 50.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .scale(scale)
                )
            } else {
                Text(
                    text = line.text,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.42f),
                    textAlign = TextAlign.Center,
                    lineHeight = 36.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .scale(scale)
                )
            }
        }
    }
}

@Composable
private fun SubtleBottomVisualizer(
    isPlaying: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    var phase by remember { mutableStateOf(0f) }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            phase += 0.18f
            delay(55)
        }
    }

    Row(
        modifier = modifier.padding(horizontal = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Bottom
    ) {
        val barCount = 32
        for (i in 0 until barCount) {
            val targetFraction = if (isPlaying) {
                0.2f + 0.75f * ((sin(phase + i * 0.55f) + 1f) / 2f)
            } else {
                0.12f
            }
            val heightFraction by animateFloatAsState(
                targetValue = targetFraction,
                animationSpec = tween(110),
                label = "vizBar"
            )
            Box(
                modifier = Modifier
                    .width(8.dp)
                    .fillMaxHeight(heightFraction)
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                    .background(accentColor.copy(alpha = 0.55f))
            )
        }
    }
}

@Composable
private fun ControlOverlayBar(
    isPlaying: Boolean,
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    pitch: Int,
    vocalVolume: Float,
    lyricOffsetMs: Long,
    lyricMode: LyricDisplayMode,
    onAction: (String, Float?) -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onAdjustLyricOffset: (Long) -> Unit,
    onResetLyricOffset: () -> Unit,
    onSelectLyricMode: (LyricDisplayMode) -> Unit,
    onBackHome: () -> Unit
) {
    val vocalPct = (vocalVolume * 100).toInt()
    val offsetSec = lyricOffsetMs / 1000f
    val playFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        try {
            playFocusRequester.requestFocus()
        } catch (_: Exception) {
        }
    }

    Column(
        modifier = Modifier
            .padding(bottom = 78.dp, start = 28.dp, end = 28.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF0F172A).copy(alpha = 0.95f))
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Focusable D-Pad + Touch Timeline Seek Bar
        TvSeekBar(
            positionMsFlow = positionMsFlow,
            durationMs = durationMs,
            onSeekTo = onSeekTo
        )

        // Control Buttons
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = onBackHome) {
                Text("Home")
            }
            Button(onClick = { onSeekRelative(-10_000L) }) {
                Text("-10s")
            }
            Button(onClick = { onAction("restart", null) }) {
                Text("Restart")
            }
            Button(
                onClick = { onAction("toggle", null) },
                modifier = Modifier.focusRequester(playFocusRequester),
                colors = ButtonDefaults.colors(
                    containerColor = Color(0xFF4F46E5),
                    focusedContainerColor = Color(0xFF6366F1),
                    contentColor = Color.White,
                    focusedContentColor = Color.White
                )
            ) {
                Text(if (isPlaying) "Pause" else "Play")
            }
            Button(onClick = { onSeekRelative(10_000L) }) {
                Text("+10s")
            }
            Button(onClick = { onAction("next", null) }) {
                Text("Skip")
            }

            Spacer(modifier = Modifier.width(4.dp))

            Button(onClick = { onAction("pitch", (pitch - 1).coerceAtLeast(-6).toFloat()) }) {
                Text("Pitch -")
            }
            Text(
                text = if (pitch > 0) "+$pitch" else "$pitch",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Button(onClick = { onAction("pitch", (pitch + 1).coerceAtMost(6).toFloat()) }) {
                Text("Pitch +")
            }

            Spacer(modifier = Modifier.width(4.dp))

            Button(onClick = { onAction("vocal_volume", (vocalVolume - 0.1f).coerceAtLeast(0f)) }) {
                Text("Vokal -")
            }
            Text(
                text = "$vocalPct%",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF34D399)
            )
            Button(onClick = { onAction("vocal_volume", (vocalVolume + 0.1f).coerceAtMost(1f)) }) {
                Text("Vokal +")
            }
        }

        // Secondary Row: Lyric Mode & Lyric Offset (-5s, -0.5s, 0.0s, +0.5s, +5s)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LyricDisplayMode.entries.forEach { mode ->
                val selected = mode == lyricMode
                Button(
                    onClick = { onSelectLyricMode(mode) },
                    colors = ButtonDefaults.colors(
                        containerColor = if (selected) Color(0xFF4F46E5) else Color(0xFF1E293B),
                        focusedContainerColor = if (selected) Color(0xFF6366F1) else Color(0xFF334155),
                        contentColor = Color.White,
                        focusedContentColor = Color.White
                    )
                ) {
                    Text(mode.label, fontSize = 12.sp)
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Button(onClick = { onAdjustLyricOffset(-5000L) }) {
                Text("-5s", fontSize = 12.sp)
            }
            Button(onClick = { onAdjustLyricOffset(-500L) }) {
                Text("-0.5s", fontSize = 12.sp)
            }
            Button(onClick = onResetLyricOffset) {
                Text(
                    text = "${if (offsetSec > 0f) "+" else ""}%.1fs".format(offsetSec),
                    fontSize = 12.sp,
                    color = Color(0xFF7DD3FC)
                )
            }
            Button(onClick = { onAdjustLyricOffset(500L) }) {
                Text("+0.5s", fontSize = 12.sp)
            }
            Button(onClick = { onAdjustLyricOffset(5000L) }) {
                Text("+5s", fontSize = 12.sp)
            }
        }
    }
}

private fun formatTimeMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val min = totalSec / 60
    val sec = totalSec % 60
    return "%02d:%02d".format(min, sec)
}

@Composable
private fun TvSeekBar(
    positionMsFlow: StateFlow<Long>,
    durationMs: Long,
    onSeekTo: (Long) -> Unit
) {
    val positionMs by positionMsFlow.collectAsStateWithLifecycle()
    var isFocused by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var previewMs by remember { mutableLongStateOf(positionMs) }

    LaunchedEffect(positionMs, isDragging) {
        if (!isDragging) {
            previewMs = positionMs
        }
    }

    val effectiveMaxMs = if (durationMs > 0L) durationMs else (previewMs + 30_000L)
    val displayedMs = if (isDragging) previewMs else positionMs
    val progress = if (effectiveMaxMs > 0L) {
        (displayedMs.toFloat() / effectiveMaxMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Row(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isFocused) Color(0xFF1E293B) else Color.Transparent)
            .then(
                if (isFocused) {
                    Modifier.border(1.5.dp, Color(0xFF818CF8), RoundedCornerShape(12.dp))
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .onFocusChanged { isFocused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            val next = (displayedMs - 5_000L).coerceIn(0L, effectiveMaxMs)
                            previewMs = next
                            onSeekTo(next)
                            return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            val next = (displayedMs + 5_000L).coerceIn(0L, effectiveMaxMs)
                            previewMs = next
                            onSeekTo(next)
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = formatTimeMs(displayedMs),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = if (isFocused) Color(0xFF7DD3FC) else Color(0xFFE2E8F0)
        )

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(26.dp)
                .pointerInput(effectiveMaxMs) {
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val target = (frac * effectiveMaxMs).toLong()
                        previewMs = target
                        onSeekTo(target)
                    }
                }
                .pointerInput(effectiveMaxMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { isDragging = true },
                        onDragEnd = {
                            isDragging = false
                            onSeekTo(previewMs)
                        },
                        onDragCancel = { isDragging = false },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                            previewMs = (frac * effectiveMaxMs).toLong()
                        }
                    )
                },
            contentAlignment = Alignment.CenterStart
        ) {
            val density = LocalDensity.current
            val trackWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
            val thumbSize = if (isFocused || isDragging) 18.dp else 12.dp
            val thumbSizePx = with(density) { thumbSize.toPx() }
            val usableWidthPx = (trackWidthPx - thumbSizePx).coerceAtLeast(1f)
            val trackHeight = if (isFocused || isDragging) 8.dp else 6.dp

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF334155))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isFocused) Color(0xFF38BDF8) else Color(0xFF6366F1))
                )
            }

            Box(
                modifier = Modifier
                    .offset { IntOffset((progress * usableWidthPx).roundToInt(), 0) }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(
                        width = 2.dp,
                        color = if (isFocused) Color(0xFF38BDF8) else Color(0xFF6366F1),
                        shape = CircleShape
                    )
            )
        }

        Text(
            text = formatTimeMs(durationMs),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF94A3B8)
        )
    }
}
