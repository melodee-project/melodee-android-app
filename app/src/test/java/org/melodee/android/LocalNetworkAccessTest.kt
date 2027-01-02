package org.melodee.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkAccessTest {
    @Test
    fun `permission constant matches Android platform permission name`() {
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", LOCAL_NETWORK_PERMISSION)
    }

    @Test
    fun `local network permission is required only on API 37 and newer`() {
        assertFalse(requiresLocalNetworkPermission(29))
        assertFalse(requiresLocalNetworkPermission(35))
        assertFalse(requiresLocalNetworkPermission(36))
        assertTrue(requiresLocalNetworkPermission(37))
        assertTrue(requiresLocalNetworkPermission(38))
    }

    @Test
    fun `system settings fallback triggers only after prior denial without rationale`() {
        assertFalse(
            shouldOpenSystemSettingsForPermission(
                wasDeniedBefore = false,
                shouldShowRationale = false,
            ),
        )
        assertFalse(
            shouldOpenSystemSettingsForPermission(
                wasDeniedBefore = false,
                shouldShowRationale = true,
            ),
        )
        assertFalse(
            shouldOpenSystemSettingsForPermission(
                wasDeniedBefore = true,
                shouldShowRationale = true,
            ),
        )
        assertTrue(
            shouldOpenSystemSettingsForPermission(
                wasDeniedBefore = true,
                shouldShowRationale = false,
            ),
        )
    }
}
