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
import com.aurelia.keyboard.R
import com.aurelia.keyboard.data.HapticLevel

/**
 * Plays the real bundled iOS 10 Keyboard Sounds (res/raw/ios_keypress_*.ogg)
 * via ultra-low-latency SoundPool paired with crisp LRA/Taptic haptic impulses.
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
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val loadedIds = mutableSetOf<Int>()
    private val soundIds = mutableMapOf<EventKind, Int>()

    init {
        soundPool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loadedIds.add(sampleId)
            }
        }
        val stdId = soundPool.load(context, R.raw.ios_keypress_standard, 1)
        val delId = soundPool.load(context, R.raw.ios_keypress_delete, 1)
        val spcId = soundPool.load(context, R.raw.ios_keypress_spacebar, 1)
        val retId = soundPool.load(context, R.raw.ios_keypress_return, 1)

        soundIds[EventKind.KEY] = stdId
        soundIds[EventKind.BACKSPACE] = delId
        soundIds[EventKind.SPACE] = spcId
        soundIds[EventKind.RETURN] = retId
        soundIds[EventKind.MODIFIER] = retId
        soundIds[EventKind.SUGGESTION] = stdId
    }

    fun perform(
        view: View,
        kind: EventKind,
        hapticLevel: HapticLevel,
        soundEnabled: Boolean,
        soundVolume: Float = 0.85f,
        hapticStrength: Float = 0.60f
    ) {
        triggerHaptic(view, kind, hapticLevel, hapticStrength)
        if (soundEnabled && kind != EventKind.TICK) {
            playIosSound(kind, soundVolume)
        }
    }

    private fun playIosSound(kind: EventKind, soundVolume: Float) {
        val sid = soundIds[kind] ?: return
        if (sid == 0 || sid !in loadedIds) return
        val base = when (kind) {
            EventKind.SPACE -> 1.0f
            EventKind.RETURN, EventKind.BACKSPACE -> 0.96f
            EventKind.MODIFIER, EventKind.SUGGESTION -> 0.86f
            else -> 0.92f
        }
        val vol = (base * soundVolume.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        if (vol <= 0.01f) return
        soundPool.play(sid, vol, vol, 1, 0, 1.0f)
    }

    private fun triggerHaptic(view: View, kind: EventKind, level: HapticLevel, strength: Float) {
        if (level == HapticLevel.OFF || strength <= 0.01f) return
        val s = strength.coerceIn(0.05f, 1.0f)
        val scaled = when (kind) {
            EventKind.TICK -> (s * 0.55f).coerceIn(0.05f, 1.0f)
            EventKind.SPACE, EventKind.RETURN -> (s * 1.12f).coerceIn(0.05f, 1.0f)
            else -> s
        }

        val vib = vibrator
        if (vib == null || !vib.hasVibrator()) {
            val constant = if (scaled < 0.45f || kind == EventKind.TICK) {
                HapticFeedbackConstants.CLOCK_TICK
            } else {
                HapticFeedbackConstants.KEYBOARD_TAP
            }
            view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
            return
        }

        try {
            // 1. Best experience on Android 11+ (API 30+): smooth continuous LRA primitive scaling!
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val primitive = if (kind == EventKind.SPACE || kind == EventKind.RETURN || scaled >= 0.72f) {
                    VibrationEffect.Composition.PRIMITIVE_CLICK
                } else {
                    VibrationEffect.Composition.PRIMITIVE_TICK
                }
                if (vib.areAllPrimitivesSupported(primitive)) {
                    val effect = VibrationEffect.startComposition()
                        .addPrimitive(primitive, scaled)
                        .compose()
                    vib.vibrate(effect)
                    return
                }
            }

            // 2. Amplitude-controlled crisp one-shot pulse (API 26+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vib.hasAmplitudeControl()) {
                val durationMs = (3L + (scaled * 9f).toLong()).coerceIn(3L, 12L)
                val amp = (28 + (scaled * 227f).toInt()).coerceIn(1, 255)
                vib.vibrate(VibrationEffect.createOneShot(durationMs, amp))
                return
            }

            // 3. Predefined fallback (API 29+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val effectId = when {
                    kind == EventKind.TICK || scaled < 0.45f -> VibrationEffect.EFFECT_TICK
                    scaled < 0.80f -> VibrationEffect.EFFECT_CLICK
                    else -> VibrationEffect.EFFECT_HEAVY_CLICK
                }
                vib.vibrate(VibrationEffect.createPredefined(effectId))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val durationMs = (3L + (scaled * 8f).toLong()).coerceIn(3L, 11L)
                vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Throwable) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
        }
    }

    fun release() {
        soundPool.release()
    }
}
