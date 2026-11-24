package com.ktw.kraigkit.haptics

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** iOS `UIImpactFeedbackGenerator.FeedbackStyle`: the host names the style; [HapticRendering] maps it. */
enum class ImpactStyle { light, medium, heavy, soft, rigid }

/** iOS `UINotificationFeedbackGenerator.FeedbackType`. */
enum class NotificationType { success, warning, error }

/** One event of a [HapticPattern] (iOS `CHHapticEvent`); times in seconds, values 0…1. */
sealed interface HapticEvent {
    val time: Double

    /** iOS `.hapticTransient`: a tap. Android has no sharpness; it is kept for the record only. */
    data class Transient(override val time: Double, val intensity: Double, val sharpness: Double) : HapticEvent

    /** iOS `.hapticContinuous`: a rumble of [duration] seconds. */
    data class Continuous(override val time: Double, val duration: Double, val intensity: Double, val sharpness: Double) : HapticEvent
}

/**
 * A named haptic timeline (iOS `CHHapticPattern`): [events] plus an optional
 * `.hapticIntensityControl` curve that scales every event's intensity. The host supplies the
 * numbers; this module only renders them.
 */
data class HapticPattern(
    val name: String,
    val events: List<HapticEvent>,
    val intensityCurve: List<CurvePoint> = emptyList(),
) {
    /** One control point (time s, multiplier 0…1). */
    data class CurvePoint(val time: Double, val value: Double)

    /** The curve's value at [t]: linear between points, held flat before the first and after the last; 1 without a curve. */
    fun intensityControl(t: Double): Double {
        if (intensityCurve.isEmpty()) return 1.0
        if (t <= intensityCurve.first().time) return intensityCurve.first().value
        for (i in 1 until intensityCurve.size) {
            val a = intensityCurve[i - 1]
            val b = intensityCurve[i]
            if (t <= b.time) {
                val span = b.time - a.time
                return if (span <= 0) b.value else a.value + (b.value - a.value) * (t - a.time) / span
            }
        }
        return intensityCurve.last().value
    }

    /** Seconds until the last event ends (a tap lasts [HapticRendering.transientMillis]). */
    val duration: Double
        get() = events.maxOfOrNull {
            when (it) {
                is HapticEvent.Transient -> it.time + HapticRendering.transientMillis / 1000.0
                is HapticEvent.Continuous -> it.time + it.duration
            }
        } ?: 0.0
}

/** A `VibrationEffect.createWaveform` input: segment lengths (ms) and amplitudes (0…255). */
class Waveform(val timings: LongArray, val amplitudes: IntArray) {
    /** For vibrators without amplitude control: segments at half strength or more are on (255), the rest off; equal neighbours merge. */
    fun onOff(): Waveform = merge(timings.toList(), amplitudes.map { if (it >= 128) 255 else 0 })

    internal companion object {
        fun merge(timings: List<Long>, amplitudes: List<Int>): Waveform {
            val t = mutableListOf<Long>()
            val a = mutableListOf<Int>()
            for (i in timings.indices) {
                if (a.isNotEmpty() && a.last() == amplitudes[i]) t[t.size - 1] = t.last() + timings[i]
                else {
                    t += timings[i]
                    a += amplitudes[i]
                }
            }
            return Waveform(t.toLongArray(), a.toIntArray())
        }
    }
}

/** Android composition primitives used for impacts (`VibrationEffect.Composition.PRIMITIVE_*`). */
enum class HapticPrimitive { tick, lowTick, click, thud }

/**
 * How one impact plays: [primitive] at [scale] where supported, else [fallbackPrimitive] (API 30),
 * else a one-shot of [oneShotMillis] at [amplitude] (1…255).
 */
data class ImpactRecipe(
    val primitive: HapticPrimitive,
    val fallbackPrimitive: HapticPrimitive,
    val scale: Float,
    val oneShotMillis: Long,
    val amplitude: Int,
)

/**
 * The documented Android equivalent of iOS haptics. Android has no sharpness parameter, amplitude
 * support varies by device, and there is no Core Haptics engine, so this is an approximation by
 * feel, never an identical timeline:
 *
 * - **Patterns** are sampled every [stepMillis] ms: each step's amplitude is the strongest event
 *   active in it, times the intensity curve at the step's middle; a tap is a [transientMillis] ms
 *   pulse (rounded up to whole steps). Equal neighbours merge into one segment.
 * - **Impacts** are composition primitives (light → tick, soft → low tick, medium / rigid → click,
 *   heavy → thud) scaled by `intensity × weight`, with a one-shot fallback.
 * - **Notifications** are short on/off rhythms (success two rising pulses, warning two, error three).
 */
object HapticRendering {
    const val stepMillis: Long = 10
    const val transientMillis: Long = 15

    /** Relative strength of each style at intensity 1 (light weakest, heavy strongest). */
    private val weight = mapOf(
        ImpactStyle.light to 0.5f,
        ImpactStyle.soft to 0.6f,
        ImpactStyle.medium to 0.75f,
        ImpactStyle.rigid to 0.85f,
        ImpactStyle.heavy to 1f,
    )

    /** One-shot lengths: rigid crisp and short, soft and heavy longer and duller. */
    private val oneShot = mapOf(
        ImpactStyle.light to 10L,
        ImpactStyle.soft to 18L,
        ImpactStyle.medium to 15L,
        ImpactStyle.rigid to 8L,
        ImpactStyle.heavy to 25L,
    )

    fun waveform(pattern: HapticPattern): Waveform {
        val end = ceil(pattern.duration * 1000 - 1e-6).toLong()
        if (end <= 0) return Waveform(LongArray(0), IntArray(0))
        val steps = ((end + stepMillis - 1) / stepMillis).toInt()
        val spans = pattern.events.map { e ->
            val start = (e.time * 1000).roundToLong()
            when (e) {
                is HapticEvent.Transient -> Triple(start, start + transientMillis, e.intensity)
                is HapticEvent.Continuous -> Triple(start, start + (e.duration * 1000).roundToLong(), e.intensity)
            }
        }
        val amplitudes = (0 until steps).map { k ->
            val from = k * stepMillis
            val to = from + stepMillis
            val strongest = spans.filter { (s, e, _) -> s < to && e > from }.maxOfOrNull { it.third } ?: 0.0
            val mid = (from + stepMillis / 2.0) / 1000.0
            (strongest * pattern.intensityControl(mid) * 255).roundToInt().coerceIn(0, 255)
        }
        return Waveform.merge(List(steps) { stepMillis }, amplitudes)
    }

    fun impact(style: ImpactStyle, intensity: Double): ImpactRecipe {
        val scale = intensity.toFloat().coerceIn(0f, 1f) * weight.getValue(style)
        val primitive = when (style) {
            ImpactStyle.light -> HapticPrimitive.tick
            ImpactStyle.soft -> HapticPrimitive.lowTick
            ImpactStyle.medium, ImpactStyle.rigid -> HapticPrimitive.click
            ImpactStyle.heavy -> HapticPrimitive.thud
        }
        val fallback = if (style == ImpactStyle.light || style == ImpactStyle.soft) HapticPrimitive.tick else HapticPrimitive.click
        return ImpactRecipe(primitive, fallback, scale, oneShot.getValue(style), (scale * 255).roundToInt().coerceIn(1, 255))
    }

    fun notification(type: NotificationType): Waveform = when (type) {
        NotificationType.success -> Waveform(longArrayOf(20, 60, 30), intArrayOf(150, 0, 255))
        NotificationType.warning -> Waveform(longArrayOf(30, 80, 20), intArrayOf(255, 0, 180))
        NotificationType.error -> Waveform(longArrayOf(25, 50, 25, 50, 25), intArrayOf(255, 0, 255, 0, 255))
    }
}

/**
 * Plays haptics (the iOS host apps' `HapticPlayer`). The host decides what plays and when, and
 * applies its own toggle; an engine applies only the system's rules.
 */
interface HapticEngine {
    /** False when the device has no vibrator or the system's touch feedback is off: play nothing. */
    val systemAllowsHaptics: Boolean

    /** iOS "Core Haptics available": patterns render faithfully (amplitude control). Without it, hosts play a fallback tap. */
    val supportsPatterns: Boolean

    fun impact(style: ImpactStyle, intensity: Double)

    fun notify(type: NotificationType)

    fun play(pattern: HapticPattern)

    /** Plays nothing (the default until a host attaches a real engine; tests). */
    object Silent : HapticEngine {
        override val systemAllowsHaptics: Boolean = false
        override val supportsPatterns: Boolean = false
        override fun impact(style: ImpactStyle, intensity: Double) = Unit
        override fun notify(type: NotificationType) = Unit
        override fun play(pattern: HapticPattern) = Unit
    }
}
