package com.aurelia.keyboard.ime

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.aurelia.keyboard.data.HapticLevel
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Single authentic iPhone-style keyboard acoustic engine (low-latency SoundPool)
 * paired with crisp LRA/Taptic-tuned short haptic impulses.
 */
class TactileFeedbackEngine(context: Context) {

    enum class EventKind { KEY, MODIFIER, SPACE, BACKSPACE, RETURN, TICK, SUGGESTION }

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val soundIds = mutableMapOf<EventKind, Int>()
    private val sampleRate = 44100

    init {
        val dir = File(context.cacheDir, "iphone_tock").apply { mkdirs() }
        // Authentic iOS keyboard acoustics: dry, ultra-short (~11ms) woody-plastic "tock"
        val keyWav = writeWavIfNeeded(File(dir, "ios_key_v2.wav"), synthesizeIosTock(freq = 510.0, snapFreq = 2600.0, durationMs = 12, noiseMix = 0.34, rngSeed = 7))
        val modWav = writeWavIfNeeded(File(dir, "ios_mod_v2.wav"), synthesizeIosTock(freq = 415.0, snapFreq = 2150.0, durationMs = 13, noiseMix = 0.28, rngSeed = 11))
        val spaceWav = writeWavIfNeeded(File(dir, "ios_space_v2.wav"), synthesizeIosTock(freq = 320.0, snapFreq = 1650.0, durationMs = 15, noiseMix = 0.24, rngSeed = 17))
        val delWav = writeWavIfNeeded(File(dir, "ios_del_v2.wav"), synthesizeIosTock(freq = 375.0, snapFreq = 1900.0, durationMs = 13, noiseMix = 0.30, rngSeed = 23))
        val retWav = writeWavIfNeeded(File(dir, "ios_ret_v2.wav"), synthesizeIosTock(freq = 445.0, snapFreq = 2300.0, durationMs = 14, noiseMix = 0.28, rngSeed = 31))

        soundIds[EventKind.KEY] = soundPool.load(keyWav.absolutePath, 1)
        soundIds[EventKind.MODIFIER] = soundPool.load(modWav.absolutePath, 1)
        soundIds[EventKind.SPACE] = soundPool.load(spaceWav.absolutePath, 1)
        soundIds[EventKind.BACKSPACE] = soundPool.load(delWav.absolutePath, 1)
        soundIds[EventKind.RETURN] = soundPool.load(retWav.absolutePath, 1)
        soundIds[EventKind.SUGGESTION] = soundIds[EventKind.MODIFIER] ?: 0
    }

    fun perform(
        view: View,
        kind: EventKind,
        hapticLevel: HapticLevel,
        soundEnabled: Boolean
    ) {
        triggerHaptic(view, kind, hapticLevel)
        if (soundEnabled && kind != EventKind.TICK) {
            playIosTock(kind)
        }
    }

    private fun playIosTock(kind: EventKind) {
        val sid = soundIds[kind] ?: return
        if (sid == 0) return
        val vol = when (kind) {
            EventKind.SPACE -> 0.62f
            EventKind.BACKSPACE -> 0.56f
            EventKind.RETURN -> 0.60f
            EventKind.MODIFIER, EventKind.SUGGESTION -> 0.50f
            else -> 0.54f
        }
        // Subtle natural micro-pitch variation on normal keys avoids robotic repetition
        val rate = if (kind == EventKind.KEY) 0.97f + (Math.random().toFloat() * 0.06f) else 1.0f
        soundPool.play(sid, vol, vol, 1, 0, rate)
    }

    /**
     * Crisp, zero-buzz Taptic-style haptics preferring hardware predefined effects (LRA).
     */
    private fun triggerHaptic(view: View, kind: EventKind, level: HapticLevel) {
        if (level == HapticLevel.OFF) return
        val vib = vibrator
        if (vib == null || !vib.hasVibrator()) {
            val constant = if (level == HapticLevel.DELICATE || kind == EventKind.TICK) {
                HapticFeedbackConstants.CLOCK_TICK
            } else {
                HapticFeedbackConstants.KEYBOARD_TAP
            }
            view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
            return
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effectId = when {
                    kind == EventKind.TICK -> VibrationEffect.EFFECT_TICK
                    level == HapticLevel.DELICATE -> VibrationEffect.EFFECT_TICK
                    level == HapticLevel.CRISP && (kind == EventKind.SPACE || kind == EventKind.RETURN) -> VibrationEffect.EFFECT_CLICK
                    level == HapticLevel.CRISP -> VibrationEffect.EFFECT_TICK
                    level == HapticLevel.TACTILE && (kind == EventKind.SPACE || kind == EventKind.RETURN) -> VibrationEffect.EFFECT_HEAVY_CLICK
                    else -> VibrationEffect.EFFECT_CLICK
                }
                vib.vibrate(VibrationEffect.createPredefined(effectId))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // Ultra-short crisp impulse (never mushy/buzzy 15ms+ vibration!)
                val durationMs = when (level) {
                    HapticLevel.DELICATE -> 3L
                    HapticLevel.CRISP -> if (kind == EventKind.SPACE || kind == EventKind.RETURN) 6L else 4L
                    HapticLevel.TACTILE -> if (kind == EventKind.SPACE || kind == EventKind.RETURN) 8L else 6L
                    HapticLevel.OFF -> return
                }
                val amp = when (level) {
                    HapticLevel.DELICATE -> 70
                    HapticLevel.CRISP -> 140
                    HapticLevel.TACTILE -> 225
                    HapticLevel.OFF -> 0
                }
                if (vib.hasAmplitudeControl()) {
                    vib.vibrate(VibrationEffect.createOneShot(durationMs, amp))
                } else {
                    vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                }
            }
        } catch (_: Throwable) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
        }
    }

    /**
     * Synthesizes an authentic iOS keyboard "tock":
     * - Crisp 1.5ms initial attack transient (dry polycarbonate tap)
     * - Short low-mid damped woody resonance
     * - Clean zero-click cosine fade-out
     */
    private fun synthesizeIosTock(
        freq: Double,
        snapFreq: Double,
        durationMs: Int,
        noiseMix: Double,
        rngSeed: Int
    ): ShortArray {
        val count = (sampleRate * durationMs) / 1000
        val out = ShortArray(count)
        val rng = Random(rngSeed)
        var lpState = 0.0
        var hpPrev = 0.0
        var hpOut = 0.0

        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            // Tight pitch drop like physical micro-key membrane
            val f = freq * (1.0 + 0.55 * exp(-t * 900.0))
            val body = sin(2.0 * PI * f * t) * exp(-t * 420.0)
            val woodHarm = sin(2.0 * PI * (freq * 2.15) * t) * exp(-t * 680.0) * 0.28
            val snap = sin(2.0 * PI * snapFreq * t) * exp(-t * 1650.0) * 0.34

            // Short band-limited dry click noise
            val raw = rng.nextDouble() * 2.0 - 1.0
            lpState += 0.38 * (raw - lpState)
            hpOut = 0.85 * (hpOut + lpState - hpPrev)
            hpPrev = lpState
            val transient = hpOut * exp(-t * 1450.0) * noiseMix

            // Smooth fade-in (0.4ms) & fade-out tail (2ms) so zero popping artifacts
            val attack = (t / 0.0004).coerceIn(0.0, 1.0)
            val release = (((count - 1 - i).toDouble() / sampleRate) / 0.002).coerceIn(0.0, 1.0)
            val mixed = (body * 0.62 + woodHarm + snap + transient) * attack * release * 0.92
            out[i] = (mixed.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun writeWavIfNeeded(file: File, pcm: ShortArray): File {
        if (file.exists() && file.length() > 100) return file
        val byteLen = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + byteLen)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(1) // Mono
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray())
            putInt(byteLen)
        }
        val body = ByteBuffer.allocate(byteLen).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { body.putShort(it) }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            out.write(body.array())
        }
        return file
    }

    fun release() {
        soundPool.release()
    }
}
