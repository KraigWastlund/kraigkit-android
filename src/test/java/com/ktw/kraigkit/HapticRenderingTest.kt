package com.ktw.kraigkit

import com.ktw.kraigkit.haptics.HapticEvent
import com.ktw.kraigkit.haptics.HapticPattern
import com.ktw.kraigkit.haptics.HapticPrimitive
import com.ktw.kraigkit.haptics.HapticRendering
import com.ktw.kraigkit.haptics.ImpactStyle
import com.ktw.kraigkit.haptics.NotificationType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure half of the haptics area: timelines → `VibrationEffect` waveforms, impact styles → primitives. */
class HapticRenderingTest {

    private val step = HapticRendering.stepMillis
    private val tap = HapticRendering.transientMillis

    @Test
    fun theCurveHoldsItsEndsAndInterpolatesLinearly() {
        val p = HapticPattern("p", listOf(HapticEvent.Continuous(0.0, 1.0, 1.0, 0.5)),
            listOf(HapticPattern.CurvePoint(0.2, 1.0), HapticPattern.CurvePoint(0.6, 0.0)))
        assertEquals(1.0, p.intensityControl(0.0), 1e-9)
        assertEquals(0.5, p.intensityControl(0.4), 1e-9)
        assertEquals(0.0, p.intensityControl(0.9), 1e-9)
        assertEquals(1.0, HapticPattern("flat", emptyList()).intensityControl(0.3), 1e-9)
    }

    @Test
    fun aPatternLastsUntilItsLastEventEnds() {
        val p = HapticPattern("p", listOf(HapticEvent.Transient(0.08, 1.0, 0.7), HapticEvent.Continuous(0.0, 0.05, 1.0, 0.1)))
        assertEquals(0.08 + tap / 1000.0, p.duration, 1e-9)
    }

    @Test
    fun twoTapsBecomeTwoPulsesWithAGap() {
        val p = HapticPattern("doubleTap", listOf(HapticEvent.Transient(0.0, 0.7, 0.5), HapticEvent.Transient(0.08, 1.0, 0.7)))
        val w = HapticRendering.waveform(p)
        // Pulses are rounded up to whole steps.
        val pulse = (tap + step - 1) / step * step
        assertArrayEquals(longArrayOf(pulse, 80 - pulse, pulse), w.timings)
        assertArrayEquals(intArrayOf(179, 0, 255), w.amplitudes)
        assertEquals(80 + pulse, w.timings.sum())
    }

    @Test
    fun aRumbleFollowsTheIntensityCurve() {
        val p = HapticPattern("fade", listOf(HapticEvent.Continuous(0.0, 0.1, 1.0, 0.1)),
            listOf(HapticPattern.CurvePoint(0.0, 1.0), HapticPattern.CurvePoint(0.1, 0.0)))
        val w = HapticRendering.waveform(p)
        assertEquals(100L, w.timings.sum())
        // Strictly falling: every step its own, weaker segment.
        for (i in 1 until w.amplitudes.size) assertTrue(w.amplitudes[i] < w.amplitudes[i - 1])
        assertTrue(w.amplitudes.first() > 200)
        assertTrue(w.amplitudes.last() < 30)
    }

    @Test
    fun overlappingEventsTakeTheStrongerOne() {
        val p = HapticPattern("hit", listOf(HapticEvent.Transient(0.0, 1.0, 0.9), HapticEvent.Continuous(0.0, 0.05, 0.4, 0.1)))
        val w = HapticRendering.waveform(p)
        assertEquals(255, w.amplitudes.first())
        assertEquals(102, w.amplitudes.last())
        assertEquals(50L, w.timings.sum())
    }

    @Test
    fun equalNeighboursMergeAndNothingIsLeftOver() {
        val p = HapticPattern("buzz", listOf(HapticEvent.Continuous(0.0, 0.3, 0.6, 0.3)))
        val w = HapticRendering.waveform(p)
        assertArrayEquals(longArrayOf(300), w.timings)
        assertArrayEquals(intArrayOf(153), w.amplitudes)
    }

    @Test
    fun anEmptyPatternIsAnEmptyWaveform() {
        val w = HapticRendering.waveform(HapticPattern("none", emptyList()))
        assertEquals(0, w.timings.size)
    }

    @Test
    fun onOffWaveformsKeepTheStrongParts() {
        val p = HapticPattern("fade", listOf(HapticEvent.Continuous(0.0, 0.1, 1.0, 0.1)),
            listOf(HapticPattern.CurvePoint(0.0, 1.0), HapticPattern.CurvePoint(0.1, 0.0)))
        val w = HapticRendering.waveform(p).onOff()
        assertTrue(w.amplitudes.all { it == 0 || it == 255 })
        assertEquals(100L, w.timings.sum())
        assertArrayEquals(intArrayOf(255, 0), w.amplitudes)
    }

    @Test
    fun impactsScaleWithIntensityAndStyle() {
        for (style in ImpactStyle.entries) {
            val full = HapticRendering.impact(style, 1.0)
            val half = HapticRendering.impact(style, 0.5)
            assertEquals(full.scale / 2, half.scale, 1e-6f)
            assertTrue(full.scale in 0f..1f)
            assertTrue(full.oneShotMillis > 0)
            assertTrue(full.amplitude in 1..255)
        }
        val order = listOf(ImpactStyle.light, ImpactStyle.soft, ImpactStyle.medium, ImpactStyle.rigid, ImpactStyle.heavy)
        val scales = order.map { HapticRendering.impact(it, 1.0).scale }
        assertEquals(scales.sorted(), scales)
        assertEquals(1f, HapticRendering.impact(ImpactStyle.heavy, 1.0).scale, 1e-6f)
        assertEquals(1f, HapticRendering.impact(ImpactStyle.heavy, 3.0).scale, 1e-6f)
        assertEquals(0f, HapticRendering.impact(ImpactStyle.light, -1.0).scale, 1e-6f)
    }

    @Test
    fun impactPrimitivesMatchTheStylesFeel() {
        assertEquals(HapticPrimitive.tick, HapticRendering.impact(ImpactStyle.light, 1.0).primitive)
        assertEquals(HapticPrimitive.lowTick, HapticRendering.impact(ImpactStyle.soft, 1.0).primitive)
        assertEquals(HapticPrimitive.click, HapticRendering.impact(ImpactStyle.medium, 1.0).primitive)
        assertEquals(HapticPrimitive.click, HapticRendering.impact(ImpactStyle.rigid, 1.0).primitive)
        assertEquals(HapticPrimitive.thud, HapticRendering.impact(ImpactStyle.heavy, 1.0).primitive)
        // Every fallback is an API 30 primitive.
        for (style in ImpactStyle.entries) {
            assertTrue(HapticRendering.impact(style, 1.0).fallbackPrimitive in setOf(HapticPrimitive.tick, HapticPrimitive.click))
        }
    }

    @Test
    fun notificationsAreDistinctShortRhythms() {
        val shapes = NotificationType.entries.map { HapticRendering.notification(it) }
        for (w in shapes) {
            assertEquals(w.timings.size, w.amplitudes.size)
            assertTrue(w.timings.sum() < 400)
        }
        assertEquals(2, shapes[NotificationType.success.ordinal].amplitudes.count { it > 0 })
        assertEquals(3, shapes[NotificationType.error.ordinal].amplitudes.count { it > 0 })
    }
}
