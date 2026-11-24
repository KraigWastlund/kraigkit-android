package com.ktw.kraigkit.haptics

import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings

/**
 * [HapticEngine] on the device vibrator, rendered by [HapticRendering].
 *
 * System rules: nothing plays without a vibrator or when the system's touch feedback is off.
 * On API 33+ every effect is a `USAGE_TOUCH` vibration, so the system applies its touch-feedback /
 * touch-intensity setting itself (off → nothing plays). Below API 33 the engine watches
 * `Settings.System.HAPTIC_FEEDBACK_ENABLED` (a content observer, not polled) and plays nothing
 * while it is 0. Patterns are "supported" only with amplitude control (the closest Android match to
 * iOS's Core Haptics check); without it the host plays its fallback tap.
 */
class VibratorHapticEngine(
    context: Context,
    private val log: (isProblem: Boolean, message: String) -> Unit = { _, _ -> },
) : HapticEngine {
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)
    private val resolver = context.applicationContext.contentResolver

    @Volatile
    private var touchFeedbackOn: Boolean = readTouchFeedback()

    private val hasVibrator: Boolean = vibrator?.hasVibrator() == true
    private val hasAmplitudeControl: Boolean = hasVibrator && vibrator?.hasAmplitudeControl() == true
    private val primitives: Set<HapticPrimitive> = supportedPrimitives()
    private var failuresLogged = 0

    init {
        legacyTouchFeedbackKey()?.let { key ->
            resolver.registerContentObserver(
                Settings.System.getUriFor(key), false,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        touchFeedbackOn = readTouchFeedback()
                    }
                },
            )
        }
        log(false, "haptics: vibrator=$hasVibrator amplitude=$hasAmplitudeControl primitives=${primitives.joinToString()}")
    }

    override val systemAllowsHaptics: Boolean get() = hasVibrator && touchFeedbackOn

    override val supportsPatterns: Boolean get() = hasAmplitudeControl

    override fun impact(style: ImpactStyle, intensity: Double) {
        if (!systemAllowsHaptics) return
        val recipe = HapticRendering.impact(style, intensity)
        if (recipe.scale <= 0f) return
        val primitive = when {
            recipe.primitive in primitives -> recipe.primitive
            recipe.fallbackPrimitive in primitives -> recipe.fallbackPrimitive
            else -> null
        }
        val id = primitive?.let(::primitiveId)
        val effect = if (id != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            VibrationEffect.startComposition().addPrimitive(id, recipe.scale).compose()
        } else {
            val amplitude = if (hasAmplitudeControl) recipe.amplitude else VibrationEffect.DEFAULT_AMPLITUDE
            VibrationEffect.createOneShot(recipe.oneShotMillis, amplitude)
        }
        vibrate(effect)
    }

    override fun notify(type: NotificationType) {
        if (!systemAllowsHaptics) return
        play(HapticRendering.notification(type))
    }

    override fun play(pattern: HapticPattern) {
        if (!systemAllowsHaptics) return
        play(HapticRendering.waveform(pattern))
    }

    private fun play(waveform: Waveform) {
        val w = if (hasAmplitudeControl) waveform else waveform.onOff()
        if (w.timings.isEmpty() || w.amplitudes.all { it == 0 }) return
        vibrate(VibrationEffect.createWaveform(w.timings, w.amplitudes, -1))
    }

    private fun vibrate(effect: VibrationEffect) {
        val v = vibrator ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                v.vibrate(effect)
            }
        } catch (e: RuntimeException) {
            if (failuresLogged < 3) {
                failuresLogged += 1
                log(true, "haptics: vibrate failed: ${e.message}")
            }
        }
    }

    private fun readTouchFeedback(): Boolean {
        val key = legacyTouchFeedbackKey() ?: return true // API 33+: USAGE_TOUCH, the system decides
        return Settings.System.getInt(resolver, key, 1) != 0
    }

    /** The pre-API-33 touch-feedback setting; API 33 replaced it with `VibrationAttributes.USAGE_TOUCH`. */
    private fun legacyTouchFeedbackKey(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) null
        else @Suppress("DEPRECATION") Settings.System.HAPTIC_FEEDBACK_ENABLED

    private fun supportedPrimitives(): Set<HapticPrimitive> {
        val v = vibrator ?: return emptySet()
        if (!hasVibrator || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptySet()
        return HapticPrimitive.entries.filter { p ->
            val id = primitiveId(p)
            id != null && v.areAllPrimitivesSupported(id)
        }.toSet()
    }

    private fun primitiveId(p: HapticPrimitive): Int? = when (p) {
        HapticPrimitive.tick -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) VibrationEffect.Composition.PRIMITIVE_TICK else null
        HapticPrimitive.click -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) VibrationEffect.Composition.PRIMITIVE_CLICK else null
        HapticPrimitive.lowTick -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else null
        HapticPrimitive.thud -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_THUD else null
    }
}
