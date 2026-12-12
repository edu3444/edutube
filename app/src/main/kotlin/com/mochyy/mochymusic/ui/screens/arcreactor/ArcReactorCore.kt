package com.mochyy.mochymusic.ui.screens.arcreactor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs

/** Four customizable Iron Man-inspired armor editions for EduTube — ARC Reactor Player. */
enum class ArcArmorEdition(
    val id: String,
    val label: String,
    val code: String,
    val bgTop: Color,
    val bgBottom: Color,
    val shellPrimary: Color,
    val shellDark: Color,
    val shellHighlight: Color,
    val faceplatePrimary: Color,
    val faceplateDark: Color,
    val faceplateHighlight: Color,
    val eyeGlow: Color,
    val reactorCore: Color,
    val hudAccent: Color,
    val isWireframe: Boolean = false,
) {
    MARK_85(
        id = "mark85",
        label = "Mark 85",
        code = "MK-85 // NANO-TECH",
        bgTop = Color(0xFF0A0609),
        bgBottom = Color(0xFF03050A),
        shellPrimary = Color(0xFFA6141F),
        shellDark = Color(0xFF4D070D),
        shellHighlight = Color(0xFFE53935),
        faceplatePrimary = Color(0xFFDAA520),
        faceplateDark = Color(0xFF7D5808),
        faceplateHighlight = Color(0xFFFFE082),
        eyeGlow = Color(0xFF00F0FF),
        reactorCore = Color(0xFF00E5FF),
        hudAccent = Color(0xFF00F0FF),
    ),
    STEALTH(
        id = "stealth",
        label = "Stealth",
        code = "MK-XV // STEALTH OPS",
        bgTop = Color(0xFF06070B),
        bgBottom = Color(0xFF020305),
        shellPrimary = Color(0xFF1F2430),
        shellDark = Color(0xFF0C0F14),
        shellHighlight = Color(0xFF3F485E),
        faceplatePrimary = Color(0xFF2B3140),
        faceplateDark = Color(0xFF12161E),
        faceplateHighlight = Color(0xFF545F78),
        eyeGlow = Color(0xFFFF2A4B),
        reactorCore = Color(0xFFFF3D5A),
        hudAccent = Color(0xFFFF5252),
    ),
    SUPERIOR(
        id = "superior",
        label = "Superior",
        code = "MK-50S // ENDO-SYM",
        bgTop = Color(0xFF080E16),
        bgBottom = Color(0xFF03060B),
        shellPrimary = Color(0xFFC2D0DC),
        shellDark = Color(0xFF5D6C7C),
        shellHighlight = Color(0xFFF5FAFF),
        faceplatePrimary = Color(0xFFE4ECF4),
        faceplateDark = Color(0xFF7D8E9E),
        faceplateHighlight = Color(0xFFFFFFFF),
        eyeGlow = Color(0xFF38B6FF),
        reactorCore = Color(0xFF64D2FF),
        hudAccent = Color(0xFF64D2FF),
    ),
    HOLOGRAPHIC(
        id = "holographic",
        label = "Holographic",
        code = "JARVIS // HOLO-WIRE",
        bgTop = Color(0xFF02111D),
        bgBottom = Color(0xFF01070E),
        shellPrimary = Color(0x3300E5FF),
        shellDark = Color(0x1A006080),
        shellHighlight = Color(0xFF00F5FF),
        faceplatePrimary = Color(0x4000B8D4),
        faceplateDark = Color(0x1F004D66),
        faceplateHighlight = Color(0xFFA6FFFF),
        eyeGlow = Color(0xFFB2FFFF),
        reactorCore = Color(0xFF00F5FF),
        hudAccent = Color(0xFF00F5FF),
        isWireframe = true,
    ),
    ;

    companion object {
        fun of(id: String?): ArcArmorEdition = entries.firstOrNull { it.id == id } ?: MARK_85
    }
}

enum class ArcTapZone {
    FOREHEAD,
    CHIN,
    CENTER,
}

enum class ArcSwipeDirection {
    LEFT,
    RIGHT,
    UP,
    DOWN,
    NONE,
}

/** Pure-Kotlin gesture & hit-zone classifier for the interactive 3D helmet. */
object ArcGestureClassifier {
    fun classifyTapZone(y: Float, height: Float): ArcTapZone {
        if (height <= 0f) return ArcTapZone.CENTER
        val ratio = (y / height).coerceIn(0f, 1f)
        return when {
            ratio <= 0.45f -> ArcTapZone.FOREHEAD
            ratio >= 0.62f -> ArcTapZone.CHIN
            else -> ArcTapZone.CENTER
        }
    }

    fun classifySwipe(dx: Float, dy: Float, thresholdPx: Float = 72f): ArcSwipeDirection {
        val ax = abs(dx)
        val ay = abs(dy)
        if (ax < thresholdPx && ay < thresholdPx) return ArcSwipeDirection.NONE
        return if (ax >= ay) {
            if (dx > 0f) ArcSwipeDirection.RIGHT else ArcSwipeDirection.LEFT
        } else {
            if (dy < 0f) ArcSwipeDirection.UP else ArcSwipeDirection.DOWN
        }
    }
}

/** Real Android mechanical haptic feedback patterns for faceplate servo open/close & gestures. */
object ArcHaptics {
    private fun vibrator(context: Context): Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    fun mechanicalOpen(context: Context) {
        val v = vibrator(context) ?: return
        if (!v.hasVibrator()) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // 3-stage servo unlock: sharp latch click -> hydraulic glide -> lock-in thud
                val timings = longArrayOf(0, 18, 45, 30, 50, 22)
                val amplitudes = intArrayOf(0, 190, 0, 110, 0, 230)
                v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(45L)
            }
        }
    }

    fun mechanicalClose(context: Context) {
        val v = vibrator(context) ?: return
        if (!v.hasVibrator()) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val timings = longArrayOf(0, 24, 55, 38)
                val amplitudes = intArrayOf(0, 130, 0, 245)
                v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(35L)
            }
        }
    }

    fun pulse(context: Context, strong: Boolean = false) {
        val v = vibrator(context) ?: return
        if (!v.hasVibrator()) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(if (strong) 32L else 14L, if (strong) 210 else 120))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(if (strong) 30L else 14L)
            }
        }
    }
}

/** Smooth 3D tilt state (pitchX, rollY in degrees) driven by the phone's real gyroscope/rotation vector. */
@Composable
fun rememberGyroTilt(): State<Pair<Float, Float>> {
    val context = LocalContext.current
    val tilt = remember { mutableStateOf(0f to 0f) }

    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        var smoothX = 0f
        var smoothY = 0f
        var basePitch: Float? = null
        var baseRoll: Float? = null
        val rotMatrix = FloatArray(9)
        val orientation = FloatArray(3)

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rawPitch: Float
                val rawRoll: Float
                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    rawRoll = (-event.values[0] * 3.2f)
                    rawPitch = ((event.values[1] - 5.5f) * 3.0f)
                } else {
                    SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                    SensorManager.getOrientation(rotMatrix, orientation)
                    val degPitch = Math.toDegrees(orientation[1].toDouble()).toFloat()
                    val degRoll = Math.toDegrees(orientation[2].toDouble()).toFloat()
                    if (basePitch == null) {
                        basePitch = degPitch
                        baseRoll = degRoll
                    }
                    rawPitch = (degPitch - (basePitch ?: 0f)) * 0.65f
                    rawRoll = (degRoll - (baseRoll ?: 0f)) * 0.75f
                }
                val targetX = rawPitch.coerceIn(-16f, 16f)
                val targetY = rawRoll.coerceIn(-16f, 16f)
                smoothX = smoothX * 0.84f + targetX * 0.16f
                smoothY = smoothY * 0.84f + targetY * 0.16f
                tilt.value = smoothX to smoothY
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        if (sm != null && sensor != null) {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        onDispose {
            if (sm != null) {
                runCatching { sm.unregisterListener(listener) }
            }
        }
    }
    return tilt
}
