package com.nuvio.tv.baselineprofile

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    private val targetPackage = "com.nuvio.tv.baseline"

    private fun MacrobenchmarkScope.openConfiguredHome() {
        fun clickIfVisible(
            text: String,
            timeoutMs: Long = 1_500L
        ): Boolean {
            val target = device.wait(
                Until.findObject(By.text(text)),
                timeoutMs
            ) ?: return false

            target.click()
            device.waitForIdle()
            Thread.sleep(1_000L)
            return true
        }

        pressHome()
        startActivityAndWait()

        check(device.wait(
            Until.hasObject(By.pkg(targetPackage)),
            10_000L
        )) { "Profiling application did not launch" }

        clickIfVisible("Ignore", 5_000L)

        if (!clickIfVisible("Modern Home", 3_000L)) {
            clickIfVisible("Modern")
        }

        clickIfVisible("Continue without account")
        clickIfVisible("Advanced")
        clickIfVisible("Continue")
        clickIfVisible("Brandon", 5_000L)

        device.waitForIdle()
        Thread.sleep(5_000L)
    }

    // Inject real DOWN, repeat and UP events rather than
    // approximating held navigation with individual taps.
    private fun inject(
        code: Int,
        action: Int,
        downTime: Long,
        repeat: Int = 0
    ) {
        val event = KeyEvent(
            downTime,
            SystemClock.uptimeMillis(),
            action,
            code,
            repeat,
            0,
            KeyCharacterMap.VIRTUAL_KEYBOARD,
            0,
            if (repeat == 1) KeyEvent.FLAG_LONG_PRESS else 0,
            InputDevice.SOURCE_DPAD
        )

        check(
            InstrumentationRegistry.getInstrumentation()
                .uiAutomation.injectInputEvent(event, true)
        ) { "DPAD injection failed: $code/$action/$repeat" }
    }

    private fun tap(code: Int, settle: Long = 350L) {
        val downTime = SystemClock.uptimeMillis()

        inject(code, KeyEvent.ACTION_DOWN, downTime)

        try {
            Thread.sleep(35L)
        } finally {
            inject(code, KeyEvent.ACTION_UP, downTime)
        }

        Thread.sleep(settle)
    }

    private fun hold(code: Int, repeats: Int = 7) {
        val downTime = SystemClock.uptimeMillis()

        inject(code, KeyEvent.ACTION_DOWN, downTime)

        try {
            Thread.sleep(400L)

            repeat(repeats) { index ->
                inject(
                    code,
                    KeyEvent.ACTION_DOWN,
                    downTime,
                    index + 1
                )

                Thread.sleep(100L)
            }
        } finally {
            inject(code, KeyEvent.ACTION_UP, downTime)
        }

        Thread.sleep(900L)
    }

    @Test
    fun startup() {
        rule.collect(
            packageName = targetPackage,
            includeInStartupProfile = true
        ) {
            openConfiguredHome()
        }
    }

    @Test
    fun homeNavigationAndHolidayEffects() {
        rule.collect(
            packageName = targetPackage,
            includeInStartupProfile = false
        ) {
            openConfiguredHome()

            val right = KeyEvent.KEYCODE_DPAD_RIGHT
            val left = KeyEvent.KEYCODE_DPAD_LEFT
            val down = KeyEvent.KEYCODE_DPAD_DOWN
            val up = KeyEvent.KEYCODE_DPAD_UP

            // Preserve the original profile's navigation
            // and Details-screen coverage.
            repeat(6) { tap(right) }
            repeat(8) { tap(down, 500L) }
            repeat(2) { tap(up, 400L) }
            repeat(4) { tap(right) }

            tap(KeyEvent.KEYCODE_DPAD_CENTER, 3_500L)
            tap(KeyEvent.KEYCODE_BACK, 2_000L)

            repeat(4) { tap(left, 300L) }
            repeat(3) { tap(up) }

            // Return to the top using the double-Up shortcut.
            tap(up, 70L)
            tap(up, 1_200L)

            // Re-enter the poster rows from the platform strip.
            tap(down, 800L)

            // Sweep across ordinary, compact XL and summary XL
            // rows. Holiday rendering stays active throughout.
            repeat(8) {
                // Settled artwork and metadata transitions.
                tap(right, 600L)
                tap(right, 600L)

                // Held navigation and release-time catch-up.
                hold(right)
                hold(left)

                // Rapid horizontal navigation.
                repeat(4) { tap(right, 70L) }
                Thread.sleep(900L)

                // Double-Left return.
                tap(left, 70L)
                tap(left, 900L)

                // Let focus lights and snowfall run.
                Thread.sleep(800L)

                tap(down, 750L)
            }

            // Rapid vertical movement and reversals.
            repeat(4) { tap(up, 75L) }
            Thread.sleep(1_000L)

            repeat(3) { tap(down, 75L) }
            Thread.sleep(1_000L)

            tap(up, 120L)
            tap(down, 120L)
            tap(up, 900L)

            // Sustained vertical navigation.
            hold(up)
            hold(down)

            // Final landing and double-Up.
            tap(up, 70L)
            tap(up, 1_500L)

            Thread.sleep(2_000L)
        }
    }
}
