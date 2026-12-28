package com.aurelia.keyboard.ime

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.aurelia.keyboard.data.HapticLevel
import com.aurelia.keyboard.data.SoundProfile
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Provides tuned haptic impulses and 10 studio-crafted zero-asset synthesized key acoustics.
 */
class TactileFeedbackEngine(context: Context) {

    enum class EventKind { KEY, SPACE, BACKSPACE, RETURN, TICK, SUGGESTION }

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val audioExecutor = Executors.newSingleThreadExecutor()
    private val sampleRate = 24000
    private val audioCache = mutableMapOf<String, ShortArray>()

    init {
        audioExecutor.execute {
            for (profile in SoundProfile.entries) {
                if (profile == SoundProfile.OFF) continue
                audioCache["${profile.id}_key"] = synthesize(profile, pitch = 1.0f, durationMs = 26)
                audioCache["${profile.id}_space"] = synthesize(profile, pitch = 0.72f, durationMs = 34)
                audioCache["${profile.id}_del"] = synthesize(profile, pitch = 0.85f, durationMs = 22)
                audioCache["${profile.id}_ret"] = synthesize(profile, pitch = 1.14f, durationMs = 28)
            }
        }
    }

    fun perform(
        view: View,
        kind: EventKind,
        hapticLevel: HapticLevel,
        soundProfile: SoundProfile
    ) {
        triggerHaptic(view, kind, hapticLevel)
        triggerSound(kind, soundProfile)
    }

    private fun triggerHaptic(view: View, kind: EventKind, level: HapticLevel) {
        if (level == HapticLevel.OFF) return
        val vib = vibrator
        if (vib == null || !vib.hasVibrator()) {
            view.performHapticFeedback(
                HapticFeedbackConstants.KEYBOARD_TAP,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
            )
            return
        }

        val scale = level.amplitude / 255f
        val durationMs = when (kind) {
            EventKind.TICK -> 6L
            EventKind.SUGGESTION -> 10L
            EventKind.KEY -> 11L
            EventKind.BACKSPACE -> 13L
            EventKind.SPACE -> 16L
            EventKind.RETURN -> 18L
        }
        val amp = when (kind) {
            EventKind.TICK -> (level.amplitude * 0.55f).toInt().coerceIn(1, 255)
            EventKind.SPACE, EventKind.RETURN -> (level.amplitude * 1.15f).toInt().coerceIn(1, 255)
            else -> level.amplitude.coerceIn(1, 255)
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (vib.hasAmplitudeControl()) {
                    vib.vibrate(VibrationEffect.createOneShot(durationMs, amp))
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val effectId = when {
                        scale < 0.35f || kind == EventKind.TICK -> VibrationEffect.EFFECT_TICK
                        kind == EventKind.SPACE || kind == EventKind.RETURN -> VibrationEffect.EFFECT_HEAVY_CLICK
                        else -> VibrationEffect.EFFECT_CLICK
                    }
                    vib.vibrate(VibrationEffect.createPredefined(effectId))
                } else {
                    vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }
        } catch (_: Throwable) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun triggerSound(kind: EventKind, profile: SoundProfile) {
        if (profile == SoundProfile.OFF) return
        val suffix = when (kind) {
            EventKind.SPACE -> "space"
            EventKind.BACKSPACE -> "del"
            EventKind.RETURN -> "ret"
            EventKind.TICK -> return
            EventKind.SUGGESTION -> "ret"
            EventKind.KEY -> "key"
        }
        val pcm = audioCache["${profile.id}_$suffix"] ?: return
        audioExecutor.execute {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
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
                track.setVolume(if (profile == SoundProfile.CRYSTAL || profile == SoundProfile.SILK) 0.28f else 0.38f)
                track.play()
                Thread.sleep(44)
                track.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun synthesize(profile: SoundProfile, pitch: Float, durationMs: Int): ShortArray {
        val count = (sampleRate * durationMs) / 1000
        val out = ShortArray(count)
        val rng = Random(42)

        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val p = i.toDouble() / count
            val noise = rng.nextDouble() * 2.0 - 1.0
            val sample = when (profile) {
                SoundProfile.SILK -> {
                    val body = sin(2.0 * PI * (980.0 - 420.0 * p) * pitch * t) * exp(-t * 210.0)
                    val breath = noise * exp(-t * 520.0) * 0.22
                    (body * 0.72 + breath) * 0.78
                }
                SoundProfile.CERAMIC -> {
                    val ping = sin(2.0 * PI * (1950.0 - 500.0 * p) * pitch * t) * exp(-t * 250.0)
                    val shimmer = sin(2.0 * PI * 3420.0 * pitch * t) * exp(-t * 460.0) * 0.3
                    (ping * 0.65 + shimmer + noise * exp(-t * 920.0) * 0.26) * 0.74
                }
                SoundProfile.THOCK -> {
                    val low = sin(2.0 * PI * (230.0 - 105.0 * p) * pitch * t) * exp(-t * 135.0)
                    val mid = sin(2.0 * PI * (610.0 - 290.0 * p) * pitch * t) * exp(-t * 310.0) * 0.38
                    (low * 0.8 + mid + noise * exp(-t * 700.0) * 0.16) * 0.88
                }
                SoundProfile.CHERRY_LINEAR -> {
                    val down = sin(2.0 * PI * (480.0 - 180.0 * p) * pitch * t) * exp(-t * 190.0)
                    val slide = noise * exp(-t * 620.0) * 0.24
                    (down * 0.7 + slide) * 0.78
                }
                SoundProfile.CHERRY_TACTILE -> {
                    val bump = sin(2.0 * PI * (1320.0 - 420.0 * p) * pitch * t) * exp(-t * 320.0)
                    val bottom = sin(2.0 * PI * (380.0 - 120.0 * p) * pitch * t) * exp(-t * 165.0) * 0.55
                    val click = noise * exp(-t * 820.0) * 0.28
                    (bump * 0.52 + bottom + click) * 0.78
                }
                SoundProfile.TYPEWRITER -> {
                    val snap = noise * exp(-t * 950.0) * 0.72
                    val metal = sin(2.0 * PI * 2780.0 * pitch * t) * exp(-t * 420.0) * 0.35
                    val thud = sin(2.0 * PI * 510.0 * pitch * t) * exp(-t * 240.0) * 0.38
                    (snap + metal + thud) * 0.72
                }
                SoundProfile.WATER_DROP -> {
                    val f = (480.0 + 520.0 * p) * pitch
                    sin(2.0 * PI * f * t) * exp(-t * 155.0) * 0.82
                }
                SoundProfile.SOFT_WOOD -> {
                    val knock = sin(2.0 * PI * (360.0 - 150.0 * p) * pitch * t) * exp(-t * 180.0)
                    val resonant = sin(2.0 * PI * 720.0 * pitch * t) * exp(-t * 290.0) * 0.32
                    (knock * 0.78 + resonant + noise * exp(-t * 850.0) * 0.12) * 0.82
                }
                SoundProfile.CRYSTAL -> {
                    val c1 = sin(2.0 * PI * 2600.0 * pitch * t) * exp(-t * 220.0)
                    val c2 = sin(2.0 * PI * 3920.0 * pitch * t) * exp(-t * 360.0) * 0.38
                    (c1 * 0.65 + c2) * 0.68
                }
                SoundProfile.VELVET_POP -> {
                    val f = (300.0 + 210.0 * p) * pitch
                    sin(2.0 * PI * f * t) * exp(-t * 240.0) * 0.85
                }
                SoundProfile.OFF -> 0.0
            }
            out[i] = (sample.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    fun release() {
        audioExecutor.shutdownNow()
    }
}
