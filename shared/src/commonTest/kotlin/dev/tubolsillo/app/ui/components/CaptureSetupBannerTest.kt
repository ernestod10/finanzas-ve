package dev.tubolsillo.app.ui.components

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureSetupBannerTest {

    private val now = 1_000_000L

    @Test
    fun `sin acceso a notificaciones se muestra aunque nunca se haya descartado`() {
        assertTrue(
            shouldShowCaptureSetupBanner(
                notificationListener = false,
                dismissedUntilMs = null,
                nowMs = now,
            )
        )
    }

    @Test
    fun `con acceso a notificaciones nunca se muestra`() {
        assertFalse(
            shouldShowCaptureSetupBanner(
                notificationListener = true,
                dismissedUntilMs = null,
                nowMs = now,
            )
        )
        assertFalse(
            shouldShowCaptureSetupBanner(
                notificationListener = true,
                dismissedUntilMs = now + CAPTURE_BANNER_DISMISS_MILLIS,
                nowMs = now,
            )
        )
    }

    @Test
    fun `descarte vigente lo oculta hasta que vence`() {
        val until = now + CAPTURE_BANNER_DISMISS_MILLIS
        assertFalse(
            shouldShowCaptureSetupBanner(
                notificationListener = false,
                dismissedUntilMs = until,
                nowMs = now,
            )
        )
        assertFalse(
            shouldShowCaptureSetupBanner(
                notificationListener = false,
                dismissedUntilMs = until,
                nowMs = until - 1,
            )
        )
        assertTrue(
            shouldShowCaptureSetupBanner(
                notificationListener = false,
                dismissedUntilMs = until,
                nowMs = until,
            )
        )
    }
}
