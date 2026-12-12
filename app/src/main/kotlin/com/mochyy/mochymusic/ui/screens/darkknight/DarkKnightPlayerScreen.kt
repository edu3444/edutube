package com.mochyy.mochymusic.ui.screens.darkknight

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.mochyy.mochymusic.LocalPlayerConnection
import com.mochyy.mochymusic.di.AiFusionEntryPoint
import com.mochyy.mochymusic.ui.screens.ai.AiFusionRoute
import com.mochyy.mochymusic.ui.screens.arcreactor.ArcHaptics
import com.mochyy.mochymusic.ui.screens.arcreactor.ArcSwipeDirection
import com.mochyy.mochymusic.ui.screens.arcreactor.rememberGyroTilt
import com.mochyy.mochymusic.ui.screens.stems.EduStemStudioRoute
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

const val DarkKnightPlayerRoute = "dark_knight_player"

@Composable
fun DarkKnightPlayerScreen(
    navController: NavController,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val entry = remember(app) {
        EntryPointAccessors.fromApplication(app, AiFusionEntryPoint::class.java)
    }
    val stemEngine = remember(entry) { entry.eduStemEngine() }
    val playerConnection = LocalPlayerConnection.current
    val mediaMetadata by (playerConnection?.mediaMetadata?.collectAsState() ?: remember { mutableStateOf(null) })
    val isPlaying by (playerConnection?.isPlaying?.collectAsState() ?: remember { mutableStateOf(false) })
    val scope = rememberCoroutineScope()

    var settings by remember { mutableStateOf(DarkKnightPrefs.load(app)) }
    val edition = settings.edition

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var manualRotX by remember { mutableFloatStateOf(0f) }
    var manualRotY by remember { mutableFloatStateOf(0f) }
    var hudFeedback by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var showCustomizeDialog by remember { mutableStateOf(false) }

    // Real-time audio levels from EduStemAudioProcessor (zero audio alteration)
    var bassLevel by remember { mutableFloatStateOf(0f) }
    var vocalLevel by remember { mutableFloatStateOf(0f) }
    var drumLevel by remember { mutableFloatStateOf(0f) }
    var highLevel by remember { mutableFloatStateOf(0f) }

    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(1L) }

    val gyroTilt by rememberGyroTilt()
    val openProgress = remember { Animatable(if (isPlaying) 1f else 0f) }
    val eyeFlash = remember { Animatable(0f) }

    val infinite = rememberInfiniteTransition(label = "dk_loop")
    val rgbPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "dk_rgb",
    )
    val eqPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(8000, easing = LinearEasing), RepeatMode.Restart),
        label = "dk_eq",
    )
    val smokePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "dk_smoke",
    )

    fun updateSettings(transform: (DarkKnightSettings) -> DarkKnightSettings) {
        val next = transform(settings)
        settings = next
        DarkKnightPrefs.save(app, next)
    }

    DisposableEffect(stemEngine) {
        stemEngine.liveMetersEnabled = true
        onDispose { stemEngine.liveMetersEnabled = false }
    }

    // Automatic mechanical opening when playback starts & closing when paused
    LaunchedEffect(isPlaying) {
        if (isPlaying) {
            openProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.66f, stiffness = Spring.StiffnessLow),
            )
        } else {
            openProgress.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
            )
        }
    }

    // Real-time 30 FPS (or 15 FPS in Power Saver) audio meter & timeline poll
    LaunchedEffect(playerConnection, isPlaying, settings.powerSaver) {
        while (true) {
            if (isPlaying) {
                bassLevel = stemEngine.meterBass
                vocalLevel = stemEngine.meterVocals
                drumLevel = stemEngine.meterDrums
                highLevel = stemEngine.meterOther
            } else {
                bassLevel *= 0.85f
                vocalLevel *= 0.85f
                drumLevel *= 0.85f
                highLevel *= 0.85f
            }
            playerConnection?.player?.let { p ->
                positionMs = p.currentPosition.coerceAtLeast(0L)
                durationMs = p.duration.takeIf { it > 0L } ?: 1L
            }
            delay(if (settings.powerSaver) 66L else 33L)
        }
    }

    LaunchedEffect(hudFeedback) {
        if (hudFeedback != null) {
            delay(1800L)
            hudFeedback = null
        }
    }

    fun showHud(msg: String) {
        hudFeedback = msg
    }

    fun toggleCowlAndPlayback() {
        val opening = !isPlaying
        if (opening) {
            ArcHaptics.mechanicalOpen(context)
            if (settings.mechanicalSfx) DarkKnightServoSfx.play(opening = true)
            playerConnection?.play()
            showHud("CASCO DESPLEGADO · REPRODUCIENDO")
            scope.launch {
                eyeFlash.snapTo(1f)
                eyeFlash.animateTo(0f, tween(550))
            }
        } else {
            ArcHaptics.mechanicalClose(context)
            if (settings.mechanicalSfx) DarkKnightServoSfx.play(opening = false)
            playerConnection?.pause()
            showHud("CASCO SELLADO · PAUSA")
        }
    }

    fun cycleEyeMode() {
        val next = settings.eyeMode.next()
        updateSettings { it.copy(eyeMode = next) }
        ArcHaptics.pulse(context, strong = false)
        showHud("OJOS: ${next.label.uppercase(Locale.ROOT)} (${next.modeDesc.uppercase(Locale.ROOT)})")
    }

    fun adjustVolume(raise: Boolean) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val dir = if (raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) }
        val cur = runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        val max = runCatching { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15).coerceAtLeast(1)
        ArcHaptics.pulse(context, strong = false)
        showHud("VOLUMEN ${(cur * 100) / max}%")
    }

    fun switchTrack(next: Boolean) {
        ArcHaptics.pulse(context, strong = true)
        if (next) {
            playerConnection?.seekToNext()
            showHud("SIGUIENTE PISTA ⟫")
        } else {
            playerConnection?.seekToPrevious()
            showHud("⟪ PISTA ANTERIOR")
        }
    }

    fun openBatcomputerAi() {
        ArcHaptics.pulse(context, strong = true)
        showHud("BATCOMPUTER // ASISTENTE IA")
        navController.navigate(AiFusionRoute)
    }

    val density = LocalDensity.current.density
    val progressFraction = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    val activeEyeColor = settings.eyeMode.resolveColor(rgbPhase, bassLevel, vocalLevel, highLevel)
    val pulseOsc = (0.5f + 0.5f * sin(eqPhase * (PI / 180.0) * settings.pulseSpeed * 2.0)).toFloat()
    val eyeBrightness = (
        (if (isPlaying) 0.55f + bassLevel * 0.35f + pulseOsc * 0.12f else 0.28f + pulseOsc * 0.08f) *
            settings.eyeIntensity + eyeFlash.value * 0.4f
        ).coerceIn(0.18f, 1.0f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(edition.bgTop, edition.bgBottom))),
    ) {
        // Batcave ambient atmosphere: spotlights, particles, subtle mist
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawBatcaveAtmosphere(
                edition = edition,
                eyeColor = activeEyeColor,
                smokePhase = smokePhase,
                bass = bassLevel,
                openAmount = openProgress.value,
                powerSaver = settings.powerSaver,
            )
        }

        // Main interactive 3D Batman Cowl Viewport (all 8 gestures)
        var lastTapAt by remember { mutableLongStateOf(0L) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val downTime = System.currentTimeMillis()
                        val startPos = firstDown.position
                        var lastPos = startPos
                        var multiTouchUsed = false
                        var longPressFired = false

                        val longPressJob = scope.launch {
                            delay(550L)
                            if (!multiTouchUsed && (lastPos - startPos).getDistance() < 36f) {
                                longPressFired = true
                                openBatcomputerAi()
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val active = event.changes.filter { it.pressed }
                            if (active.size >= 2) {
                                multiTouchUsed = true
                                longPressJob.cancel()
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (zoom != 1f) {
                                    zoomScale = (zoomScale * zoom).coerceIn(0.72f, 1.55f)
                                }
                                if (pan != Offset.Zero) {
                                    manualRotY = (manualRotY + pan.x * 0.16f).coerceIn(-28f, 28f)
                                    manualRotX = (manualRotX - pan.y * 0.14f).coerceIn(-24f, 24f)
                                }
                                event.changes.forEach { it.consume() }
                            } else if (active.size == 1) {
                                lastPos = active.first().position
                                if ((lastPos - startPos).getDistance() > 36f) {
                                    longPressJob.cancel()
                                }
                            }
                            if (event.changes.none { it.pressed }) {
                                longPressJob.cancel()
                                break
                            }
                        }

                        if (!multiTouchUsed && !longPressFired) {
                            val dx = lastPos.x - startPos.x
                            val dy = lastPos.y - startPos.y
                            when (DarkKnightGestures.classifySingleSwipe(dx, dy)) {
                                ArcSwipeDirection.RIGHT -> switchTrack(next = true)
                                ArcSwipeDirection.LEFT -> switchTrack(next = false)
                                ArcSwipeDirection.UP -> adjustVolume(raise = true)
                                ArcSwipeDirection.DOWN -> adjustVolume(raise = false)
                                ArcSwipeDirection.NONE -> {
                                    if (System.currentTimeMillis() - downTime < 550L) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastTapAt < 300L) {
                                            lastTapAt = 0L
                                            cycleEyeMode()
                                        } else {
                                            lastTapAt = now
                                            scope.launch {
                                                delay(305L)
                                                if (lastTapAt == now) {
                                                    lastTapAt = 0L
                                                    toggleCowlAndPlayback()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 3D Parallax + Two-Finger Rotation + Pinch Zoom Viewport
            Box(
                modifier = Modifier
                    .size(346.dp)
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        rotationX = (-gyroTilt.first + manualRotX).coerceIn(-30f, 30f)
                        rotationY = (gyroTilt.second + manualRotY).coerceIn(-30f, 30f)
                        cameraDistance = 14f * density
                    },
                contentAlignment = Alignment.Center,
            ) {
                val lift = openProgress.value

                // Layer 1: Inner Bat-Cowl Cranium + Pointed Ears + Bat-Emblem Core + Holographic EQ
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawCowlBaseAndHologram(
                        edition = edition,
                        eyeColor = activeEyeColor,
                        openProgress = lift,
                        bass = bassLevel,
                        vocal = vocalLevel,
                        drum = drumLevel,
                        high = highLevel,
                        eqPhase = eqPhase,
                        progressFraction = progressFraction,
                    )
                }

                // Layer 2: Album cover integrated inside the opened helmet core
                if (lift > 0.1f) {
                    val coverAlpha = ((lift - 0.1f) / 0.9f).coerceIn(0f, 1f)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .padding(top = 34.dp)
                            .alpha(coverAlpha)
                            .graphicsLayer {
                                val s = 0.72f + 0.28f * lift
                                scaleX = s
                                scaleY = s
                            }
                            .size(144.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(activeEyeColor.copy(alpha = 0.16f)),
                    ) {
                        AsyncImage(
                            model = mediaMetadata?.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(136.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .alpha(0.94f),
                        )
                    }
                }

                // Layer 3A: Articulated Left Cheek Titanium/Carbon Plate (slides left & rotates)
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = -lift * 58f * density
                            translationY = lift * 14f * density
                            rotationZ = -lift * 16f
                            rotationY = -lift * 28f
                            cameraDistance = 12f * density
                        },
                ) {
                    drawLateralCheekPlate(edition = edition, isLeft = true)
                }

                // Layer 3B: Articulated Right Cheek Titanium/Carbon Plate (slides right & rotates)
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = lift * 58f * density
                            translationY = lift * 14f * density
                            rotationZ = lift * 16f
                            rotationY = lift * 28f
                            cameraDistance = 12f * density
                        },
                ) {
                    drawLateralCheekPlate(edition = edition, isLeft = false)
                }

                // Layer 3C: Articulated Chin / Jaw Guard (drops mechanically)
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationY = lift * 42f * density
                            rotationX = -lift * 24f
                            cameraDistance = 12f * density
                        },
                ) {
                    drawChinGuard(edition = edition)
                }

                // Layer 3D: Articulated Frontal Brow Shield + Smart LED Eyes (elevates upward)
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationY = -lift * 148f * density
                            rotationX = lift * 60f
                            scaleX = 1f - lift * 0.14f
                            scaleY = 1f - lift * 0.18f
                            cameraDistance = 12f * density
                        },
                ) {
                    drawFrontalBrowAndEyes(
                        edition = edition,
                        eyeColor = activeEyeColor,
                        eyeBrightness = eyeBrightness,
                        glowScale = settings.glowRadius,
                        bass = bassLevel,
                    )
                }
            }
        }

        // Top HUD: Edition Switcher + Eye Mode + Customizer + Help + Close
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "EDUTUBE // DARK KNIGHT",
                        color = activeEyeColor,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        text = edition.code,
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(onClick = { showCustomizeDialog = true }) {
                    Icon(Icons.Rounded.Tune, contentDescription = "Personalizar ojos y casco", tint = activeEyeColor)
                }
                IconButton(onClick = { showGuide = true }) {
                    Icon(Icons.Rounded.HelpOutline, contentDescription = "Gestos", tint = Color.White.copy(alpha = 0.8f))
                }
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cerrar", tint = Color.White)
                }
            }

            // 6 Armor Editions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DarkKnightEdition.entries.forEach { item ->
                    val selected = edition == item
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) item.hudAccent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) item.hudAccent else Color.White.copy(alpha = 0.16f),
                        ),
                        modifier = Modifier.clickable {
                            updateSettings { it.copy(edition = item, eyeMode = item.defaultEyeMode) }
                            ArcHaptics.pulse(context, strong = false)
                            showHud("EDICIÓN: ${item.label.uppercase(Locale.ROOT)}")
                        },
                    ) {
                        Text(
                            text = item.label,
                            color = if (selected) item.hudAccent else Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }

        // Bottom Batcomputer HUD: Track info + Controls + EduStem / IA shortcuts
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(visible = hudFeedback != null, enter = fadeIn(), exit = fadeOut()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = activeEyeColor.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, activeEyeColor.copy(alpha = 0.7f)),
                ) {
                    Text(
                        text = hudFeedback.orEmpty(),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }

            Text(
                text = mediaMetadata?.title ?: "Toca el casco para activar",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = mediaMetadata?.artists?.joinToString { it.name }?.takeIf { it.isNotBlank() }
                    ?: "Modo reposo · Toca la máscara",
                color = activeEyeColor.copy(alpha = 0.88f),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconButton(onClick = { switchTrack(next = false) }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Anterior", tint = Color.White)
                }
                Surface(
                    shape = CircleShape,
                    color = activeEyeColor.copy(alpha = 0.22f),
                    border = BorderStroke(1.5.dp, activeEyeColor),
                    modifier = Modifier
                        .size(48.dp)
                        .clickable { toggleCowlAndPlayback() },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                            tint = Color.White,
                        )
                    }
                }
                IconButton(onClick = { switchTrack(next = true) }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Siguiente", tint = Color.White)
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${formatDkTime(positionMs)} / ${formatDkTime(durationMs)}",
                    color = Color.White.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.labelSmall,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier.clickable { navController.navigate(EduStemStudioRoute) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Equalizer, contentDescription = null, tint = activeEyeColor, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("EduStem", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier.clickable { openBatcomputerAi() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = activeEyeColor, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.size(4.dp))
                        Text("Batcomputer IA", color = Color.White, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    if (showCustomizeDialog) {
        AlertDialog(
            onDismissRequest = { showCustomizeDialog = false },
            title = { Text("Ojos inteligentes y sistema") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Modo de ojos LED", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BatmanEyeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.eyeMode == mode,
                                onClick = { updateSettings { it.copy(eyeMode = mode) } },
                                label = { Text("${mode.label} (${mode.modeDesc})") },
                            )
                        }
                    }
                    Text("Intensidad: ${(settings.eyeIntensity * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.eyeIntensity,
                        onValueChange = { updateSettings { s -> s.copy(eyeIntensity = it) } },
                        valueRange = 0.2f..1.0f,
                    )
                    Text("Velocidad de pulsación: ${String.format(Locale.US, "%.1fx", settings.pulseSpeed)}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.pulseSpeed,
                        onValueChange = { updateSettings { s -> s.copy(pulseSpeed = it) } },
                        valueRange = 0.4f..2.5f,
                    )
                    Text("Brillo / Bloom: ${(settings.glowRadius * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.glowRadius,
                        onValueChange = { updateSettings { s -> s.copy(glowRadius = it) } },
                        valueRange = 0.3f..1.6f,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Sonidos mecánicos de apertura", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = settings.mechanicalSfx,
                            onCheckedChange = { updateSettings { s -> s.copy(mechanicalSfx = it) } },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Modo ahorro energético", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = settings.powerSaver,
                            onCheckedChange = { updateSettings { s -> s.copy(powerSaver = it) } },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCustomizeDialog = false }) { Text("Listo") }
            },
        )
    }

    if (showGuide) {
        AlertDialog(
            onDismissRequest = { showGuide = false },
            title = { Text("Controles Dark Knight Player") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("• Pulsación simple: Abrir/cerrar casco y reproducir/pausar")
                    Text("• Doble pulsación: Cambiar color de ojos LED")
                    Text("• Deslizar horizontal: Siguiente / anterior canción")
                    Text("• Deslizar vertical: Subir / bajar volumen")
                    Text("• Pulsación prolongada: Activar Batcomputer IA")
                    Text("• Arrastrar con dos dedos: Rotar casco 3D")
                    Text("• Pinza con dos dedos: Ampliar / reducir")
                    Text("• Giroscopio: Perspectiva 3D al inclinar el móvil")
                }
            },
            confirmButton = {
                TextButton(onClick = { showGuide = false }) { Text("Entendido") }
            },
        )
    }
}

private fun DrawScope.drawBatcaveAtmosphere(
    edition: DarkKnightEdition,
    eyeColor: Color,
    smokePhase: Float,
    bass: Float,
    openAmount: Float,
    powerSaver: Boolean,
) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.45f

    // Batcave overhead volumetric spotlight cone
    val beamPath = Path().apply {
        moveTo(cx - size.width * 0.14f, 0f)
        lineTo(cx + size.width * 0.14f, 0f)
        lineTo(cx + size.width * 0.55f, size.height * 0.88f)
        lineTo(cx - size.width * 0.55f, size.height * 0.88f)
        close()
    }
    drawPath(
        path = beamPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                edition.hudAccent.copy(alpha = 0.09f + bass * 0.06f),
                eyeColor.copy(alpha = 0.04f + openAmount * 0.04f),
                Color.Transparent,
            ),
        ),
    )

    if (powerSaver) return

    // Subtle drifting mist & metallic cave particles
    for (i in 0 until 4) {
        val drift = sin(smokePhase * 2 * PI + i * 1.4).toFloat() * size.width * 0.08f
        val my = size.height * (0.28f + i * 0.18f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(edition.titaniumHighlight.copy(alpha = 0.06f + bass * 0.04f), Color.Transparent),
                center = Offset(cx + drift, my),
                radius = size.minDimension * 0.42f,
            ),
            radius = size.minDimension * 0.42f,
            center = Offset(cx + drift, my),
        )
    }

    val pCount = 24
    for (i in 0 until pCount) {
        val seed = (i * 61.7f) % 1f
        val x = size.width * (((seed * 1.31f + sin(smokePhase * 2 * PI + i).toFloat() * 0.025f) % 1f + 1f) % 1f)
        val y = size.height * (1f - (((smokePhase + i / pCount.toFloat()) % 1f + 1f) % 1f))
        drawCircle(
            color = eyeColor.copy(alpha = (0.14f + (i % 3) * 0.08f + bass * 0.18f).coerceIn(0f, 0.65f)),
            radius = 1.5f + (i % 3) * 1.0f,
            center = Offset(x, y),
        )
    }
}

private fun DrawScope.drawCowlBaseAndHologram(
    edition: DarkKnightEdition,
    eyeColor: Color,
    openProgress: Float,
    bass: Float,
    vocal: Float,
    drum: Float,
    high: Float,
    eqPhase: Float,
    progressFraction: Float,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.56f

    // Pointed Batman ears + sculpted cranial dome with 3D metallic shading
    val cowlShell = Path().apply {
        moveTo(w * 0.25f, h * 0.03f) // Left ear tip
        lineTo(w * 0.34f, h * 0.24f)
        lineTo(w * 0.43f, h * 0.20f)
        lineTo(cx, h * 0.19f)
        lineTo(w * 0.57f, h * 0.20f)
        lineTo(w * 0.66f, h * 0.24f)
        lineTo(w * 0.75f, h * 0.03f) // Right ear tip
        lineTo(w * 0.82f, h * 0.36f)
        lineTo(w * 0.85f, h * 0.58f)
        lineTo(w * 0.76f, h * 0.82f)
        lineTo(cx, h * 0.91f)
        lineTo(w * 0.24f, h * 0.82f)
        lineTo(w * 0.15f, h * 0.58f)
        lineTo(w * 0.18f, h * 0.36f)
        close()
    }

    drawPath(
        path = cowlShell,
        brush = Brush.linearGradient(
            colors = listOf(edition.titaniumHighlight, edition.titaniumPrimary, edition.titaniumDark),
            start = Offset(w * 0.20f, h * 0.06f),
            end = Offset(w * 0.82f, h * 0.88f),
        ),
    )
    drawPath(
        path = cowlShell,
        color = if (edition.isWireframe) edition.titaniumHighlight else edition.metallicTrim.copy(alpha = 0.65f),
        style = Stroke(width = if (edition.isWireframe) 2.8f else 2.2f),
    )

    // Beveled metallic ridge along ears for physical weight
    drawLine(edition.titaniumHighlight.copy(alpha = 0.55f), Offset(w * 0.25f, h * 0.03f), Offset(w * 0.22f, h * 0.34f), strokeWidth = 2.4f)
    drawLine(edition.titaniumHighlight.copy(alpha = 0.55f), Offset(w * 0.75f, h * 0.03f), Offset(w * 0.78f, h * 0.34f), strokeWidth = 2.4f)

    // Inner Batcomputer Holographic Chamber
    val chamber = Path().apply {
        moveTo(cx, h * 0.25f)
        lineTo(w * 0.72f, h * 0.34f)
        lineTo(w * 0.74f, h * 0.62f)
        lineTo(w * 0.62f, h * 0.80f)
        lineTo(cx, h * 0.85f)
        lineTo(w * 0.38f, h * 0.80f)
        lineTo(w * 0.26f, h * 0.62f)
        lineTo(w * 0.28f, h * 0.34f)
        close()
    }
    drawPath(
        path = chamber,
        brush = Brush.radialGradient(
            colors = listOf(
                eyeColor.copy(alpha = 0.10f + openProgress * 0.24f),
                Color(0xFF03060B),
            ),
            center = Offset(cx, cy),
            radius = w * 0.34f,
        ),
    )
    drawPath(
        path = chamber,
        color = eyeColor.copy(alpha = 0.25f + openProgress * 0.6f),
        style = Stroke(width = 1.8f),
    )

    // Holographic Bat-Emblem watermark + Circular Equalizer when opened
    if (openProgress > 0.06f) {
        val bat = Path().apply {
            moveTo(cx, cy - h * 0.06f)
            lineTo(cx + w * 0.03f, cy - h * 0.09f)
            lineTo(cx + w * 0.05f, cy - h * 0.04f)
            lineTo(cx + w * 0.22f, cy - h * 0.07f)
            lineTo(cx + w * 0.14f, cy + h * 0.03f)
            lineTo(cx + w * 0.05f, cy + h * 0.02f)
            lineTo(cx, cy + h * 0.09f)
            lineTo(cx - w * 0.05f, cy + h * 0.02f)
            lineTo(cx - w * 0.14f, cy + h * 0.03f)
            lineTo(cx - w * 0.22f, cy - h * 0.07f)
            lineTo(cx - w * 0.05f, cy - h * 0.04f)
            lineTo(cx - w * 0.03f, cy - h * 0.09f)
            close()
        }
        drawPath(bat, color = edition.emblemGlow.copy(alpha = 0.25f * openProgress))

        val innerR = w * 0.205f
        val bars = 44
        for (i in 0 until bars) {
            val rad = (i * (360f / bars) + eqPhase * 0.35f) * (PI / 180.0)
            val band = when (i % 4) {
                0 -> bass
                1 -> drum
                2 -> vocal
                else -> high
            }
            val wave = (0.35f + 0.65f * abs(sin(rad * 3.0 + eqPhase * 0.04))).toFloat()
            val len = (6f + band * wave * w * 0.085f) * openProgress
            val p1 = Offset(cx + (innerR * cos(rad)).toFloat(), cy + (innerR * sin(rad)).toFloat())
            val p2 = Offset(cx + ((innerR + len) * cos(rad)).toFloat(), cy + ((innerR + len) * sin(rad)).toFloat())
            drawLine(
                color = eyeColor.copy(alpha = (0.45f + band * 0.55f) * openProgress),
                start = p1,
                end = p2,
                strokeWidth = 3f,
                cap = StrokeCap.Round,
            )
        }

        val arcR = w * 0.265f
        drawArc(
            color = eyeColor.copy(alpha = 0.88f * openProgress),
            startAngle = -90f,
            sweepAngle = 360f * progressFraction,
            useCenter = false,
            topLeft = Offset(cx - arcR, cy - arcR),
            size = Size(arcR * 2, arcR * 2),
            style = Stroke(width = 4.5f, cap = StrokeCap.Round),
        )
    }
}

private fun DrawScope.drawLateralCheekPlate(edition: DarkKnightEdition, isLeft: Boolean) {
    val w = size.width
    val h = size.height
    val plate = if (isLeft) {
        Path().apply {
            moveTo(w * 0.20f, h * 0.42f)
            lineTo(w * 0.42f, h * 0.52f)
            lineTo(w * 0.44f, h * 0.72f)
            lineTo(w * 0.26f, h * 0.78f)
            lineTo(w * 0.17f, h * 0.58f)
            close()
        }
    } else {
        Path().apply {
            moveTo(w * 0.80f, h * 0.42f)
            lineTo(w * 0.58f, h * 0.52f)
            lineTo(w * 0.56f, h * 0.72f)
            lineTo(w * 0.74f, h * 0.78f)
            lineTo(w * 0.83f, h * 0.58f)
            close()
        }
    }

    drawPath(
        path = plate,
        brush = Brush.linearGradient(
            colors = listOf(edition.carbonWeave, edition.carbonPlate, edition.titaniumDark),
        ),
    )
    drawPath(
        path = plate,
        color = edition.metallicTrim.copy(alpha = 0.6f),
        style = Stroke(width = 2f),
    )
}

private fun DrawScope.drawChinGuard(edition: DarkKnightEdition) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val chin = Path().apply {
        moveTo(w * 0.36f, h * 0.70f)
        lineTo(cx, h * 0.74f)
        lineTo(w * 0.64f, h * 0.70f)
        lineTo(w * 0.61f, h * 0.88f)
        lineTo(cx, h * 0.92f)
        lineTo(w * 0.39f, h * 0.88f)
        close()
    }
    drawPath(
        path = chin,
        brush = Brush.verticalGradient(listOf(edition.titaniumHighlight, edition.titaniumPrimary, edition.titaniumDark)),
    )
    drawPath(chin, color = edition.metallicTrim.copy(alpha = 0.65f), style = Stroke(width = 2f))
}

private fun DrawScope.drawFrontalBrowAndEyes(
    edition: DarkKnightEdition,
    eyeColor: Color,
    eyeBrightness: Float,
    glowScale: Float,
    bass: Float,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f

    // Sculpted angular brow & nose bridge cowl shield
    val browShield = Path().apply {
        moveTo(w * 0.24f, h * 0.30f)
        lineTo(cx, h * 0.22f)
        lineTo(w * 0.76f, h * 0.30f)
        lineTo(w * 0.80f, h * 0.52f)
        lineTo(w * 0.58f, h * 0.58f)
        lineTo(cx, h * 0.66f)
        lineTo(w * 0.42f, h * 0.58f)
        lineTo(w * 0.20f, h * 0.52f)
        close()
    }
    drawPath(
        path = browShield,
        brush = Brush.linearGradient(
            colors = listOf(edition.titaniumHighlight, edition.titaniumPrimary, edition.titaniumDark),
            start = Offset(w * 0.25f, h * 0.25f),
            end = Offset(w * 0.75f, h * 0.65f),
        ),
    )
    drawPath(
        path = browShield,
        color = if (edition.isWireframe) edition.titaniumHighlight else edition.metallicTrim.copy(alpha = 0.7f),
        style = Stroke(width = 2.2f),
    )

    // Angular furrowed Batman LED eyes + selective bloom
    val leftEye = Path().apply {
        moveTo(w * 0.26f, h * 0.43f)
        lineTo(w * 0.44f, h * 0.485f)
        lineTo(w * 0.42f, h * 0.525f)
        lineTo(w * 0.28f, h * 0.49f)
        close()
    }
    val rightEye = Path().apply {
        moveTo(w * 0.74f, h * 0.43f)
        lineTo(w * 0.56f, h * 0.485f)
        lineTo(w * 0.58f, h * 0.525f)
        lineTo(w * 0.72f, h * 0.49f)
        close()
    }

    val haloR = w * (0.11f + bass * 0.045f) * glowScale
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(eyeColor.copy(alpha = eyeBrightness * 0.55f), Color.Transparent),
            center = Offset(w * 0.35f, h * 0.48f),
            radius = haloR,
        ),
        radius = haloR,
        center = Offset(w * 0.35f, h * 0.48f),
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(eyeColor.copy(alpha = eyeBrightness * 0.55f), Color.Transparent),
            center = Offset(w * 0.65f, h * 0.48f),
            radius = haloR,
        ),
        radius = haloR,
        center = Offset(w * 0.65f, h * 0.48f),
    )

    drawPath(leftEye, color = eyeColor.copy(alpha = eyeBrightness))
    drawPath(rightEye, color = eyeColor.copy(alpha = eyeBrightness))
    drawPath(leftEye, color = Color.White.copy(alpha = eyeBrightness * 0.9f), style = Stroke(width = 2f))
    drawPath(rightEye, color = Color.White.copy(alpha = eyeBrightness * 0.9f), style = Stroke(width = 2f))
}

private fun formatDkTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}
