package org.melodee.android.live.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerInfoFeaturesTest {
    @Test
    fun `catalog sort is offered from Melodee 1_15_0 onward`() {
        assertTrue(ServerInfo(serverVersion = "1.15.0").supportsCatalogSort)
        assertTrue(ServerInfo(serverVersion = "1.17.0").supportsCatalogSort)
        assertTrue(ServerInfo(serverVersion = "v1.15.3").supportsCatalogSort)
        assertTrue(ServerInfo(serverVersion = "2.0.0").supportsCatalogSort)
        assertFalse(ServerInfo(serverVersion = "1.14.9").supportsCatalogSort)
        assertFalse(ServerInfo(serverVersion = "1.9.0").supportsCatalogSort)
        assertFalse(ServerInfo(serverVersion = "").supportsCatalogSort)
        assertFalse(ServerInfo(serverVersion = "development").supportsCatalogSort)
    }
}
