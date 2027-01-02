package dev.od.cusemit

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Launches the real app, walks through every panel on the rail and saves a
 * screenshot of each, failing if the activity dies on the way. Screenshots land
 * in the app's external files directory (`adb pull` them from
 * /sdcard/Android/data/dev.od.cusemit/files/smoke).
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val shots = File(instrumentation.targetContext.getExternalFilesDir(null), "smoke").apply {
        deleteRecursively()
        mkdirs()
    }

    private fun shot(name: String) {
        SystemClock.sleep(900)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        File(shots, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun everyPanelOpens() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            SystemClock.sleep(2500)
            shot("00-clock")
            val width = device.displayWidth
            val height = device.displayHeight
            val density = instrumentation.targetContext.resources.displayMetrics.density
            // The rail is centred on the right edge: ten buttons and a divider.
            val compact = width / density < 600
            val button = (if (compact) 46 else 50) * density
            val gap = 3 * density
            val divider = 9 * density
            val total = 10 * button + 10 * gap + divider
            val x = (width - (if (compact) 7 + 3 + 22 else 12 + 5 + 28) * density).toInt()
            val names = listOf("voice", "amoled", "brightness", "background", "clock", "display", "position", "timers", "monitor", "about")
            names.forEachIndexed { index, name ->
                val offset = index * (button + gap) + (if (index >= 7) divider + gap else 0f) + button / 2
                val y = ((height - total) / 2 + offset).toInt()
                device.click(x, y)
                shot("%02d-%s".format(index + 1, name))
                // Scroll the panel to exercise the lower sections too.
                device.swipe(width / 3, height * 3 / 4, width / 3, height / 4, 12)
                shot("%02d-%s-scrolled".format(index + 1, name))
                device.pressBack()
                SystemClock.sleep(300)
            }
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
        }
    }

    /** Restyles the clock through the settings store and lets a short timer ring. */
    @Test
    fun clockRestylesAndTimerRings() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            SystemClock.sleep(1500)
            instrumentation.runOnMainSync {
                dev.od.cusemit.data.SettingsStore.updateNow {
                    copy(
                        clockFormat = "12h", ampmPosition = "after", showSeconds = true,
                        clockMode = "gradient", clockGradientStart = "oklch(82.8% 0.189 84.429)", clockGradientEnd = "#ff4d6d",
                        backgroundMode = "gradient", gradientStart = "#101828", gradientEnd = "#3b0764",
                        backgroundPattern = "dots", patternOpacity = 0.2,
                        showStroke = true, strokeWidth = 2.0, strokeColor = "#000000",
                        fontFamily = "Playfair+Display", customFontFamily = "", fontWeight = 700,
                        showTopText = true, topText = "Make room for what matters",
                        brightnessMode = "fixed", brightnessFixedLevel = 80.0,
                        timers = listOf(
                            dev.od.cusemit.data.TimerConfig(id = "t-bottom", label = "Tea", minutes = 0, seconds = 3, displayPosition = "bottom"),
                            dev.od.cusemit.data.TimerConfig(id = "t-float", label = "Laundry", minutes = 40, displayPosition = "floating"),
                        ),
                    )
                }
                dev.od.cusemit.data.TimerEngine.sync(dev.od.cusemit.data.SettingsStore.settings.timers)
                dev.od.cusemit.data.TimerEngine.play("t-float")
            }
            SystemClock.sleep(2500)
            shot("20-restyled")
            instrumentation.runOnMainSync { dev.od.cusemit.data.TimerEngine.play("t-bottom") }
            SystemClock.sleep(3600)
            shot("21-alarm")
            assertEquals(true, dev.od.cusemit.data.TimerEngine.state("t-bottom").isExpired)
            device.click(device.displayWidth / 2, device.displayHeight / 4)
            instrumentation.runOnMainSync {
                dev.od.cusemit.data.SettingsStore.updateNow {
                    copy(orientation = "rotate90", clockFloating = true, clockFloatScale = 1.4, clockFloatRotation = 0.0, animationMode = "flow")
                }
            }
            shot("22-rotated-floating")
            instrumentation.runOnMainSync { dev.od.cusemit.data.SettingsStore.resetToDefaults() }
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
        }
    }

    /** Swipes between the clock and the timers, then lets them take turns. */
    @Test
    fun timersFillTheScreen() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            SystemClock.sleep(1500)
            fun settings(change: dev.od.cusemit.data.ClockSettings.() -> dev.od.cusemit.data.ClockSettings) =
                instrumentation.runOnMainSync { dev.od.cusemit.data.SettingsStore.updateNow(change) }
            settings {
                copy(
                    timers = listOf(
                        dev.od.cusemit.data.TimerConfig(id = "tea", label = "Чай", minutes = 10),
                        dev.od.cusemit.data.TimerConfig(id = "oven", label = "The very long name of a timer for the oven", hours = 1),
                    ),
                )
            }
            instrumentation.runOnMainSync {
                dev.od.cusemit.data.TimerEngine.sync(dev.od.cusemit.data.SettingsStore.settings.timers)
                dev.od.cusemit.data.TimerEngine.play("tea")
                dev.od.cusemit.data.TimerEngine.play("oven")
            }
            val width = device.displayWidth
            val middle = device.displayHeight / 2
            fun left() = device.swipe(width * 3 / 4, middle, width / 6, middle, 12)
            shot("30-clock-with-dots")
            left()
            shot("31-tea")
            left()
            shot("32-oven")
            settings { copy(orientation = "rotate90", timerScreenClock = true, timerScreenLabelPosition = "bottom") }
            SystemClock.sleep(11_000)
            shot("33-oven-rotated-controls-hidden")
            settings { copy(orientation = "default", timerCarousel = true, timerCarouselClockSeconds = 2.0, timerCarouselTimerSeconds = 2.0) }
            for (turn in 1..4) {
                shot("34-carousel-$turn")
                SystemClock.sleep(1700)
            }
            settings { copy(timerCarousel = false, timerScreenTransition = "fade") }
            instrumentation.runOnMainSync { dev.od.cusemit.data.SettingsStore.resetToDefaults() }
            shot("35-back-on-the-clock")
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
        }
    }
}
