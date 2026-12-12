package com.mochyy.mochymusic.ui.screens.arcreactor

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

const val ArcReactorPlayerRoute = "arc_reactor_player"

@Composable
fun ArcReactorPlayerScreen(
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

    val prefs = remember(app) { app.getSharedPreferences("edutube_arc_reactor", Context.MODE_PRIVATE) }
    var armor by remember { mutableStateOf(ArcArmorEdition.of(prefs.getString("armor_id", null))) }
    var isHelmetOpen by remember { mutableStateOf(isPlaying) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var hudFeedback by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }

    // Real-time audio levels from EduStemAudioProcessor (zero audio alteration)
    var bassLevel by remember { mutableFloatStateOf(0f) }
    var vocalLevel by remember { mutableFloatStateOf(0f) }
    var drumLevel by remember { mutableFloatStateOf(0f) }
    var highLevel by remember { mutableFloatStateOf(0f) }

    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(1L) }

    // Real 3D gyroscope tilt
    val gyroTilt by rememberGyroTilt()

    // Mechanical faceplate animation (0f = closed, 1f = fully opened)
    val openProgress = remember { Animatable(if (isPlaying) 1f else 0f) }
    // Nanobot track-change burst animation (0f = idle, 0..1 = active sweep)
    val nanobotSweep = remember { Animatable(0f) }
    // Eye ignition flash when waking helmet
    val eyeFlash = remember { Animatable(0f) }

    val infinite = rememberInfiniteTransition(label = "arc_loop")
    val ringRotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "ring_rot",
    )
    val particlePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6500, easing = LinearEasing), RepeatMode.Restart),
        label = "particles",
    )

    // Enable zero-alteration live audio meters while ARC Reactor Player is on screen
    DisposableEffect(stemEngine) {
        stemEngine.liveMetersEnabled = true
        onDispose {
            stemEngine.liveMetersEnabled = false
        }
    }

    // Poll real audio energy + track progress at 30 FPS
    LaunchedEffect(playerConnection, isPlaying) {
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
            delay(33L)
        }
    }

    // Automatically open Iron Man's mask when music plays, and close it when paused!
    LaunchedEffect(isPlaying) {
        isHelmetOpen = isPlaying
        if (isPlaying) {
            openProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessLow),
            )
        } else {
            openProgress.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
            )
        }
    }

    // Trigger nanobot sweep whenever the track changes
    val currentTrackId = mediaMetadata?.id
    LaunchedEffect(currentTrackId) {
        if (currentTrackId != null) {
            nanobotSweep.snapTo(0f)
            nanobotSweep.animateTo(1f, animationSpec = tween(750, easing = FastOutSlowInEasing))
            nanobotSweep.snapTo(0f)
        }
    }

    // Auto-clear temporary HUD status toast
    LaunchedEffect(hudFeedback) {
        if (hudFeedback != null) {
            delay(1800L)
            hudFeedback = null
        }
    }

    fun showHud(msg: String) {
        hudFeedback = msg
    }

    fun openHelmetAndPlay() {
        isHelmetOpen = true
        ArcHaptics.mechanicalOpen(context)
        playerConnection?.play()
        showHud("CASCO ABIERTO · REPRODUCIENDO")
        scope.launch {
            eyeFlash.snapTo(1f)
            eyeFlash.animateTo(0f, tween(550))
        }
        scope.launch {
            openProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessLow),
            )
        }
    }

    fun closeHelmetAndPause() {
        isHelmetOpen = false
        ArcHaptics.mechanicalClose(context)
        playerConnection?.pause()
        showHud("CASCO CERRADO · MODO REPOSO")
        scope.launch {
            openProgress.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
            )
        }
    }

    fun adjustVolume(raise: Boolean) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val dir = if (raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) }
        val cur = runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        val max = runCatching { am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15).coerceAtLeast(1)
        val pct = (cur * 100) / max
        ArcHaptics.pulse(context, strong = false)
        showHud("VOLUMEN $pct%")
    }

    fun triggerTrackSwitch(next: Boolean) {
        ArcHaptics.pulse(context, strong = true)
        if (next) {
            playerConnection?.seekToNext()
            showHud("SIGUIENTE PISTA ⟫")
        } else {
            playerConnection?.seekToPrevious()
            showHud("⟪ PISTA ANTERIOR")
        }
        scope.launch {
            nanobotSweep.snapTo(0f)
            nanobotSweep.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
            nanobotSweep.snapTo(0f)
        }
    }

    fun triggerJarvisAi() {
        ArcHaptics.pulse(context, strong = true)
        showHud("J.A.R.V.I.S. // INICIANDO EDUMUSIC IA")
        navController.navigate(AiFusionRoute)
    }

    val density = LocalDensity.current.density
    val progressFraction = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(armor.bgTop, armor.bgBottom),
                ),
            ),
    ) {
        // Background holographic ambient grid & floating particles
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawAmbientHologram(
                armor = armor,
                phase = particlePhase,
                bass = bassLevel,
                openAmount = openProgress.value,
            )
        }

        // Main interactive 3D Helmet Viewport (all 8 gestures handled cleanly here!)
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
                            val moved = (lastPos - startPos).getDistance()
                            if (!multiTouchUsed && moved < 36f) {
                                longPressFired = true
                                triggerJarvisAi()
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val activePointers = event.changes.filter { it.pressed }
                            if (activePointers.size >= 2) {
                                multiTouchUsed = true
                                longPressJob.cancel()
                                val zoom = event.calculateZoom()
                                if (zoom != 1f) {
                                    zoomScale = (zoomScale * zoom).coerceIn(0.75f, 1.55f)
                                    showHud("ZOOM ${(zoomScale * 100).toInt()}%")
                                }
                                event.changes.forEach { it.consume() }
                            } else if (activePointers.size == 1) {
                                lastPos = activePointers.first().position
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
                            val swipe = ArcGestureClassifier.classifySwipe(dx, dy, thresholdPx = 72f)
                            when (swipe) {
                                ArcSwipeDirection.RIGHT -> triggerTrackSwitch(next = true)
                                ArcSwipeDirection.LEFT -> triggerTrackSwitch(next = false)
                                ArcSwipeDirection.UP -> adjustVolume(raise = true)
                                ArcSwipeDirection.DOWN -> adjustVolume(raise = false)
                                ArcSwipeDirection.NONE -> {
                                    if (System.currentTimeMillis() - downTime < 550L) {
                                        when (ArcGestureClassifier.classifyTapZone(startPos.y, size.height.toFloat())) {
                                            ArcTapZone.FOREHEAD -> openHelmetAndPlay()
                                            ArcTapZone.CHIN -> closeHelmetAndPause()
                                            ArcTapZone.CENTER -> {
                                                if (isHelmetOpen) closeHelmetAndPause() else openHelmetAndPlay()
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
            // 3D Parallax + Pinch-to-Zoom container
            Box(
                modifier = Modifier
                    .size(340.dp)
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        rotationX = -gyroTilt.first
                        rotationY = gyroTilt.second
                        cameraDistance = 14f * density
                    },
                contentAlignment = Alignment.Center,
            ) {
                // Layer 1: Helmet outer shell + interior holographic chamber + circular EQ
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawHelmetCranialShell(
                        armor = armor,
                        openProgress = openProgress.value,
                        bass = bassLevel,
                        vocal = vocalLevel,
                        drum = drumLevel,
                        high = highLevel,
                        ringRotation = ringRotation,
                        progressFraction = progressFraction,
                    )
                }

                // Layer 2: Holographic interior album/video cover playing RIGHT INSIDE Iron Man's open face!
                if (openProgress.value > 0.08f) {
                    val holoAlpha = ((openProgress.value - 0.08f) / 0.92f).coerceIn(0f, 1f)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .alpha(holoAlpha)
                            .graphicsLayer {
                                val s = 0.72f + 0.28f * openProgress.value
                                scaleX = s
                                scaleY = s
                            }
                            .padding(top = 12.dp),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(168.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(armor.reactorCore.copy(alpha = 0.18f)),
                        ) {
                            AsyncImage(
                                model = mediaMetadata?.thumbnailUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(158.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .alpha(0.95f),
                            )
                        }
                    }
                }

                // Layer 3: Articulated Mechanical Faceplate + Bass-Reactive LED Eyes
                val liftFraction = openProgress.value
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationY = -liftFraction * 165f * density
                            rotationX = liftFraction * 64f
                            scaleX = 1f - liftFraction * 0.16f
                            scaleY = 1f - liftFraction * 0.20f
                            cameraDistance = 12f * density
                        },
                ) {
                    drawArticulatedFaceplate(
                        armor = armor,
                        bass = bassLevel,
                        drum = drumLevel,
                        eyeFlash = eyeFlash.value,
                        isPlaying = isPlaying,
                    )
                }

                // Layer 4: Nanobot swarm transition overlay on track change
                if (nanobotSweep.value > 0f) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawNanobotWave(
                            armor = armor,
                            sweep = nanobotSweep.value,
                        )
                    }
                }
            }
        }

        // Top HUD Bar: Armor Code + Close + Gesture Guide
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
                        text = "EDUTUBE // ARC REACTOR",
                        color = armor.hudAccent,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        text = armor.code,
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(onClick = { showGuide = true }) {
                    Icon(
                        imageVector = Icons.Rounded.HelpOutline,
                        contentDescription = "Gestos",
                        tint = armor.hudAccent,
                    )
                }
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cerrar",
                        tint = Color.White,
                    )
                }
            }

            // 4 Armor Edition Switcher Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ArcArmorEdition.entries.forEach { edition ->
                    val selected = armor == edition
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) edition.hudAccent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) edition.hudAccent else Color.White.copy(alpha = 0.16f),
                        ),
                        modifier = Modifier.clickable {
                            armor = edition
                            prefs.edit().putString("armor_id", edition.id).apply()
                            ArcHaptics.pulse(context, strong = false)
                            showHud("ARMADURA: ${edition.label.uppercase(Locale.ROOT)}")
                        },
                    ) {
                        Text(
                            text = edition.label,
                            color = if (selected) edition.hudAccent else Color.White.copy(alpha = 0.78f),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }

        // Bottom Holographic Track Telemetry + Gesture Feedback + JARVIS shortcut
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(
                visible = hudFeedback != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = armor.hudAccent.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, armor.hudAccent.copy(alpha = 0.65f)),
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
                text = mediaMetadata?.title ?: "Toca la frente del casco para activar",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = mediaMetadata?.artists?.joinToString { it.name }?.takeIf { it.isNotBlank() }
                    ?: if (isHelmetOpen) "Reproductor holográfico activo" else "Modo reposo · Toca la máscara",
                color = armor.hudAccent.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "${formatArcTime(positionMs)} / ${formatArcTime(durationMs)}",
                    color = Color.White.copy(alpha = 0.65f),
                    style = MaterialTheme.typography.labelSmall,
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = armor.hudAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, armor.hudAccent.copy(alpha = 0.45f)),
                    modifier = Modifier.clickable { triggerJarvisAi() },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = armor.hudAccent,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "J.A.R.V.I.S. IA",
                            color = armor.hudAccent,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Text(
                text = "Frente: Abrir/Play · Barbilla: Pausar/Cerrar · Deslizar ↔ Pistas · ↕ Volumen · Mantener: IA",
                color = Color.White.copy(alpha = 0.45f),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
            )
        }
    }

    if (showGuide) {
        AlertDialog(
            onDismissRequest = { showGuide = false },
            title = { Text("Controles táctiles ARC Reactor") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("• Tocar la frente: Abrir casco y reproducir")
                    Text("• Tocar la barbilla: Pausar y cerrar")
                    Text("• Deslizar derecha / izquierda: Siguiente / Anterior (con nanobots)")
                    Text("• Deslizar arriba / abajo: Subir / bajar volumen")
                    Text("• Mantener pulsado: Abrir asistente J.A.R.V.I.S. IA")
                    Text("• Pellizcar con dos dedos: Ampliar / alejar casco 3D")
                    Text("• Inclinar el móvil: Rotación 3D por giroscopio")
                }
            },
            confirmButton = {
                TextButton(onClick = { showGuide = false }) { Text("Entendido") }
            },
        )
    }
}

private fun DrawScope.drawAmbientHologram(
    armor: ArcArmorEdition,
    phase: Float,
    bass: Float,
    openAmount: Float,
) {
    val cx = size.width * 0.5f
    val cy = size.height * 0.47f
    val glowRadius = size.minDimension * (0.45f + bass * 0.14f + openAmount * 0.08f)

    // Reactive bass aura behind helmet
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                armor.reactorCore.copy(alpha = (0.16f + bass * 0.24f + openAmount * 0.12f).coerceIn(0f, 0.55f)),
                Color.Transparent,
            ),
            center = Offset(cx, cy),
            radius = glowRadius,
        ),
        radius = glowRadius,
        center = Offset(cx, cy),
    )

    // Subtle HUD crosshair & telemetry arcs
    val ringR = size.minDimension * 0.44f
    drawCircle(
        color = armor.hudAccent.copy(alpha = 0.09f),
        radius = ringR,
        center = Offset(cx, cy),
        style = Stroke(width = 1.2f),
    )

    // Floating holographic particles
    val count = 28
    for (i in 0 until count) {
        val seed = (i * 73.13f) % 1f
        val rawX = seed * 1.37f + sin(phase * 2 * PI + i).toFloat() * 0.03f
        val normX = ((rawX % 1f) + 1f) % 1f
        val rawY = phase + i / count.toFloat()
        val normY = 1f - (((rawY % 1f) + 1f) % 1f)
        val x = size.width * normX
        val y = size.height * normY
        val r = 1.6f + (i % 3) * 1.1f + bass * 1.8f
        drawCircle(
            color = armor.hudAccent.copy(alpha = (0.18f + (i % 4) * 0.08f + bass * 0.2f).coerceIn(0f, 0.75f)),
            radius = r,
            center = Offset(x, y),
        )
    }
}

private fun DrawScope.drawHelmetCranialShell(
    armor: ArcArmorEdition,
    openProgress: Float,
    bass: Float,
    vocal: Float,
    drum: Float,
    high: Float,
    ringRotation: Float,
    progressFraction: Float,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val cy = h * 0.5f

    // Outer iconic helmet silhouette (cranial dome + cheek armor + articulated jaw)
    val jawDrop = openProgress * h * 0.045f
    val shellPath = Path().apply {
        moveTo(cx, h * 0.07f)
        cubicTo(w * 0.78f, h * 0.07f, w * 0.89f, h * 0.24f, w * 0.88f, h * 0.48f)
        lineTo(w * 0.82f, h * 0.72f)
        lineTo(w * 0.67f, h * 0.89f + jawDrop)
        lineTo(cx, h * 0.93f + jawDrop)
        lineTo(w * 0.33f, h * 0.89f + jawDrop)
        lineTo(w * 0.18f, h * 0.72f)
        lineTo(w * 0.12f, h * 0.48f)
        cubicTo(w * 0.11f, h * 0.24f, w * 0.22f, h * 0.07f, cx, h * 0.07f)
        close()
    }

    drawPath(
        path = shellPath,
        brush = Brush.linearGradient(
            colors = listOf(armor.shellHighlight, armor.shellPrimary, armor.shellDark),
            start = Offset(w * 0.2f, h * 0.08f),
            end = Offset(w * 0.85f, h * 0.92f),
        ),
    )

    drawPath(
        path = shellPath,
        color = if (armor.isWireframe) armor.shellHighlight else armor.shellHighlight.copy(alpha = 0.5f),
        style = Stroke(width = if (armor.isWireframe) 3f else 2.2f),
    )

    // Side ear/temple mechanical pods
    drawLine(
        color = armor.hudAccent.copy(alpha = 0.45f),
        start = Offset(w * 0.13f, h * 0.40f),
        end = Offset(w * 0.18f, h * 0.62f),
        strokeWidth = 3f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = armor.hudAccent.copy(alpha = 0.45f),
        start = Offset(w * 0.87f, h * 0.40f),
        end = Offset(w * 0.82f, h * 0.62f),
        strokeWidth = 3f,
        cap = StrokeCap.Round,
    )

    // Holographic Interior Chamber (glows brightly when faceplate opens!)
    val chamberPath = Path().apply {
        moveTo(cx, h * 0.18f)
        lineTo(w * 0.74f, h * 0.26f)
        lineTo(w * 0.77f, h * 0.56f)
        lineTo(w * 0.65f, h * 0.78f)
        lineTo(cx, h * 0.83f)
        lineTo(w * 0.35f, h * 0.78f)
        lineTo(w * 0.23f, h * 0.56f)
        lineTo(w * 0.26f, h * 0.26f)
        close()
    }
    drawPath(
        path = chamberPath,
        brush = Brush.radialGradient(
            colors = listOf(
                armor.reactorCore.copy(alpha = 0.12f + openProgress * 0.28f),
                Color(0xFF040A12),
            ),
            center = Offset(cx, cy * 1.04f),
            radius = w * 0.36f,
        ),
    )
    drawPath(
        path = chamberPath,
        color = armor.hudAccent.copy(alpha = 0.25f + openProgress * 0.65f),
        style = Stroke(width = 2f),
    )

    // Circular ARC Reactor Equalizer inside the opened chamber!
    if (openProgress > 0.05f) {
        val eqCenter = Offset(cx, cy * 1.04f)
        val innerR = w * 0.165f
        val barCount = 40
        for (i in 0 until barCount) {
            val angleDeg = (i * (360f / barCount) + ringRotation * 0.4f)
            val rad = angleDeg * (PI / 180.0)
            val bandEnergy = when (i % 4) {
                0 -> bass
                1 -> drum
                2 -> vocal
                else -> high
            }
            val wave = (0.35f + 0.65f * abs(sin(rad * 3.0 + ringRotation * 0.04))).toFloat()
            val barLen = (8f + bandEnergy * wave * w * 0.11f) * openProgress
            val start = Offset(
                eqCenter.x + (innerR * cos(rad)).toFloat(),
                eqCenter.y + (innerR * sin(rad)).toFloat(),
            )
            val end = Offset(
                eqCenter.x + ((innerR + barLen) * cos(rad)).toFloat(),
                eqCenter.y + ((innerR + barLen) * sin(rad)).toFloat(),
            )
            drawLine(
                color = armor.reactorCore.copy(alpha = (0.45f + bandEnergy * 0.55f) * openProgress),
                start = start,
                end = end,
                strokeWidth = 3.2f,
                cap = StrokeCap.Round,
            )
        }

        // Track progress arc around the holographic core
        val arcR = w * 0.25f
        drawArc(
            color = armor.hudAccent.copy(alpha = 0.22f * openProgress),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(eqCenter.x - arcR, eqCenter.y - arcR),
            size = Size(arcR * 2, arcR * 2),
            style = Stroke(width = 4f),
        )
        drawArc(
            color = armor.reactorCore.copy(alpha = 0.92f * openProgress),
            startAngle = -90f,
            sweepAngle = 360f * progressFraction,
            useCenter = false,
            topLeft = Offset(eqCenter.x - arcR, eqCenter.y - arcR),
            size = Size(arcR * 2, arcR * 2),
            style = Stroke(width = 5.5f, cap = StrokeCap.Round),
        )
    }
}

private fun DrawScope.drawArticulatedFaceplate(
    armor: ArcArmorEdition,
    bass: Float,
    drum: Float,
    eyeFlash: Float,
    isPlaying: Boolean,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f

    // Iconic angular gold/titanium/holographic faceplate
    val faceplate = Path().apply {
        moveTo(w * 0.34f, h * 0.15f)
        lineTo(w * 0.44f, h * 0.22f)
        lineTo(w * 0.56f, h * 0.22f)
        lineTo(w * 0.66f, h * 0.15f)
        lineTo(w * 0.77f, h * 0.31f)
        lineTo(w * 0.74f, h * 0.57f)
        lineTo(w * 0.64f, h * 0.78f)
        lineTo(w * 0.57f, h * 0.82f)
        lineTo(w * 0.43f, h * 0.82f)
        lineTo(w * 0.36f, h * 0.78f)
        lineTo(w * 0.26f, h * 0.57f)
        lineTo(w * 0.23f, h * 0.31f)
        close()
    }

    drawPath(
        path = faceplate,
        brush = Brush.linearGradient(
            colors = listOf(armor.faceplateHighlight, armor.faceplatePrimary, armor.faceplateDark),
            start = Offset(w * 0.24f, h * 0.18f),
            end = Offset(w * 0.76f, h * 0.82f),
        ),
    )
    drawPath(
        path = faceplate,
        color = if (armor.isWireframe) armor.faceplateHighlight else Color.Black.copy(alpha = 0.55f),
        style = Stroke(width = if (armor.isWireframe) 2.6f else 2.2f),
    )

    // Cheekbone & brow sculptural seam lines
    val seamColor = if (armor.isWireframe) armor.hudAccent.copy(alpha = 0.75f) else armor.faceplateDark.copy(alpha = 0.75f)
    drawLine(seamColor, Offset(w * 0.27f, h * 0.54f), Offset(w * 0.40f, h * 0.68f), strokeWidth = 2.4f)
    drawLine(seamColor, Offset(w * 0.73f, h * 0.54f), Offset(w * 0.60f, h * 0.68f), strokeWidth = 2.4f)
    // Mouth slit
    drawLine(seamColor, Offset(w * 0.41f, h * 0.71f), Offset(w * 0.59f, h * 0.71f), strokeWidth = 4.2f, cap = StrokeCap.Round)
    // Forehead center notch
    drawLine(seamColor, Offset(cx, h * 0.22f), Offset(cx, h * 0.34f), strokeWidth = 2f)

    // Bass-reactive LED Eyes!
    val eyeIntensity = (if (isPlaying) 0.55f + bass * 0.35f + drum * 0.15f else 0.25f) + eyeFlash * 0.45f
    val clampedEye = eyeIntensity.coerceIn(0.2f, 1f)

    val leftEye = Path().apply {
        moveTo(w * 0.29f, h * 0.435f)
        lineTo(w * 0.455f, h * 0.462f)
        lineTo(w * 0.44f, h * 0.495f)
        lineTo(w * 0.31f, h * 0.482f)
        close()
    }
    val rightEye = Path().apply {
        moveTo(w * 0.71f, h * 0.435f)
        lineTo(w * 0.545f, h * 0.462f)
        lineTo(w * 0.56f, h * 0.495f)
        lineTo(w * 0.69f, h * 0.482f)
        close()
    }

    // Outer bloom halo around LED eyes
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(armor.eyeGlow.copy(alpha = clampedEye * 0.55f), Color.Transparent),
            center = Offset(w * 0.38f, h * 0.47f),
            radius = w * (0.12f + bass * 0.05f),
        ),
        radius = w * (0.12f + bass * 0.05f),
        center = Offset(w * 0.38f, h * 0.47f),
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(armor.eyeGlow.copy(alpha = clampedEye * 0.55f), Color.Transparent),
            center = Offset(w * 0.62f, h * 0.47f),
            radius = w * (0.12f + bass * 0.05f),
        ),
        radius = w * (0.12f + bass * 0.05f),
        center = Offset(w * 0.62f, h * 0.47f),
    )

    // Crisp bright LED visor core
    val eyeCoreColor = Color.White.copy(alpha = (clampedEye * 0.95f).coerceIn(0.3f, 1f))
    drawPath(leftEye, color = armor.eyeGlow.copy(alpha = clampedEye))
    drawPath(rightEye, color = armor.eyeGlow.copy(alpha = clampedEye))
    drawPath(leftEye, color = eyeCoreColor, style = Stroke(width = 2.2f))
    drawPath(rightEye, color = eyeCoreColor, style = Stroke(width = 2.2f))
}

private fun DrawScope.drawNanobotWave(
    armor: ArcArmorEdition,
    sweep: Float,
) {
    val bandCenterY = size.height * (1.1f - sweep * 1.2f)
    val bandHalf = size.height * 0.16f
    val count = 72
    for (i in 0 until count) {
        val nx = ((i * 37.7f) % 100f) / 100f
        val jitterY = (((i * 53.3f) % 100f) / 100f - 0.5f) * 2f * bandHalf
        val px = size.width * (0.14f + nx * 0.72f)
        val py = bandCenterY + jitterY
        val alpha = (1f - abs(jitterY) / bandHalf).coerceIn(0f, 1f) * (1f - abs(sweep - 0.5f) * 1.4f).coerceIn(0f, 1f)
        if (alpha > 0.04f) {
            drawCircle(
                color = armor.hudAccent.copy(alpha = alpha),
                radius = 3.2f + (i % 3) * 1.4f,
                center = Offset(px, py),
            )
        }
    }
}

private fun formatArcTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}
