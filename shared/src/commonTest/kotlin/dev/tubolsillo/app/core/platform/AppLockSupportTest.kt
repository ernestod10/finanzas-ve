package dev.tubolsillo.app.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLockSupportTest {

    @Test
    fun `solo se activa el bloqueo si el sistema puede autenticar`() {
        assertTrue(canEnableAppLock(AppLockAvailability.Available))
        assertFalse(canEnableAppLock(AppLockAvailability.NoCredentials))
        assertFalse(canEnableAppLock(AppLockAvailability.Unavailable))
    }

    @Test
    fun `sin credenciales se desactiva el bloqueo y se deja entrar`() {
        assertEquals(
            UnlockFailureAction.DisableLockAndExit,
            unlockFailureAction(AppLockAvailability.NoCredentials),
        )
    }

    @Test
    fun `un fallo temporal mantiene la pantalla de bloqueo`() {
        assertEquals(
            UnlockFailureAction.Retry,
            unlockFailureAction(AppLockAvailability.Unavailable),
        )
        assertEquals(
            UnlockFailureAction.Retry,
            unlockFailureAction(AppLockAvailability.Available),
        )
    }
}
