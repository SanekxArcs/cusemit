package dev.od.cusemit.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LightTest {
    private val points = listOf(
        LightPoint("a", 10.0, 10, 50),
        LightPoint("b", 1000.0, 90, 100),
    )

    @Test
    fun holdsFlatPastEitherEnd() {
        assertEquals(10.0, lightLevelsAt(points, 0.0).screen, 0.001)
        assertEquals(50.0, lightLevelsAt(points, 0.0).picture, 0.001)
        assertEquals(90.0, lightLevelsAt(points, 50_000.0).screen, 0.001)
    }

    @Test
    fun hitsPointsExactly() {
        assertEquals(10.0, lightLevelsAt(points, 10.0).screen, 0.001)
        assertEquals(90.0, lightLevelsAt(points, 1000.0).screen, 0.001)
    }

    @Test
    fun interpolatesOnTheLogScale() {
        // Halfway between 10 and 1000 lux on the log(lux + 1) scale is about 100 lux, not 505.
        val middle = scaleToLux((luxToScale(10.0) + luxToScale(1000.0)) / 2)
        assertEquals(50.0, lightLevelsAt(points, middle).screen, 0.01)
        assertEquals(75.0, lightLevelsAt(points, middle).picture, 0.01)
    }

    @Test
    fun orderOfPointsDoesNotMatter() {
        assertEquals(lightLevelsAt(points, 200.0).screen, lightLevelsAt(points.reversed(), 200.0).screen, 0.0)
    }

    @Test
    fun formatsLux() {
        assertEquals("0 lux", formatLux(0.0))
        assertEquals("2.5 lux", formatLux(2.5))
        assertEquals("320 lux", formatLux(320.0))
        assertEquals("12k lux", formatLux(12_000.0))
    }
}
