package org.melodee.core.auth

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAuthorizationPollerTest {
    private val request = DeviceAuthorizationRequest(
        deviceCode = "device-code",
        userCode = "ABCD-1234",
        verificationUri = "https://music.example/auth/device",
        expiresInSeconds = 600,
        intervalSeconds = 5,
    )

    private class ScriptedTransport(private val outcomes: List<DevicePollOutcome>) : DeviceAuthorizationTransport {
        var polls = 0
        override suspend fun poll(deviceCode: String): DevicePollOutcome =
            outcomes.getOrElse(polls++) { DevicePollOutcome.Pending }
    }

    private class Clock(var now: Long = 0L)

    @Test
    fun `polls at the server interval until approval`() = runTest {
        val clock = Clock()
        val transport = ScriptedTransport(
            listOf(DevicePollOutcome.Pending, DevicePollOutcome.Pending, DevicePollOutcome.Approved("token", 2_592_000, listOf("catalog.read"))),
        )
        val sleeps = mutableListOf<Long>()
        val poller = DeviceAuthorizationPoller(
            transport = transport,
            monoNowMillis = { clock.now },
            sleep = { millis -> sleeps += millis; clock.now += millis },
            wallClockMillis = { 1_000_000L },
        )
        val result = poller.await(request)
        assertTrue(result is DeviceAuthorizationResult.Approved)
        assertEquals(3, transport.polls)
        assertTrue(sleeps.all { it == 5_000L })
        assertEquals(1_000_000L + 2_592_000_000L, (result as DeviceAuthorizationResult.Approved).expiresAtMillis)
        assertEquals(listOf("catalog.read"), result.scopes)
    }

    @Test
    fun `slow_down increases the interval by five seconds`() = runTest {
        val clock = Clock()
        val transport = ScriptedTransport(
            listOf(DevicePollOutcome.Pending, DevicePollOutcome.SlowDown, DevicePollOutcome.Approved("token", 60, emptyList())),
        )
        val sleeps = mutableListOf<Long>()
        val poller = DeviceAuthorizationPoller(
            monoNowMillis = { clock.now },
            sleep = { millis -> sleeps += millis; clock.now += millis },
            wallClockMillis = { 0L },
            transport = transport,
        )
        poller.await(request)
        assertEquals(listOf(5_000L, 5_000L, 10_000L), sleeps)
    }

    @Test
    fun `denial and expiry terminate the flow`() = runTest {
        val denied = DeviceAuthorizationPoller(
            transport = ScriptedTransport(listOf(DevicePollOutcome.Denied)),
            monoNowMillis = { 0L }, sleep = { }, wallClockMillis = { 0L },
        )
        assertEquals(DeviceAuthorizationResult.Denied, denied.await(request))

        val expired = DeviceAuthorizationPoller(
            transport = ScriptedTransport(listOf(DevicePollOutcome.Expired)),
            monoNowMillis = { 0L }, sleep = { }, wallClockMillis = { 0L },
        )
        assertEquals(DeviceAuthorizationResult.Expired, expired.await(request))
    }

    @Test
    fun `the grant deadline stops polling even if the server keeps saying pending`() = runTest {
        val clock = Clock()
        val transport = ScriptedTransport(List(100) { DevicePollOutcome.Pending })
        val poller = DeviceAuthorizationPoller(
            transport = transport,
            monoNowMillis = { clock.now },
            sleep = { millis -> clock.now += millis },
            wallClockMillis = { 0L },
        )
        val result = poller.await(request.copy(expiresInSeconds = 12))
        assertEquals(DeviceAuthorizationResult.Expired, result)
        assertTrue(transport.polls <= 3)
    }

    @Test
    fun `cancellation stops further requests`() = runTest {
        val clock = Clock()
        val transport = ScriptedTransport(List(10) { DevicePollOutcome.Pending })
        val poller = DeviceAuthorizationPoller(
            transport = transport,
            monoNowMillis = { clock.now },
            sleep = { millis -> clock.now += millis },
            wallClockMillis = { 0L },
        )
        var cancelled = false
        val result = poller.await(request) { cancelled = true; true }
        assertEquals(DeviceAuthorizationResult.Cancelled, result)
        assertEquals(0, transport.polls)
    }

    @Test
    fun `transient failures back off and give up rather than spinning forever`() = runTest {
        val clock = Clock()
        val transport = ScriptedTransport(List(20) { DevicePollOutcome.Failed("network", "offline") })
        val sleeps = mutableListOf<Long>()
        val poller = DeviceAuthorizationPoller(
            transport = transport,
            monoNowMillis = { clock.now },
            sleep = { millis -> sleeps += millis; clock.now += millis },
            wallClockMillis = { 0L },
            maxConsecutiveFailures = 3,
        )
        val result = poller.await(request)
        assertTrue(result is DeviceAuthorizationResult.Failed)
        assertEquals(3, transport.polls)
        assertTrue(sleeps.last() > sleeps.first())
    }

    @Test
    fun `an approved response without a usable credential is rejected`() = runTest {
        val poller = DeviceAuthorizationPoller(
            transport = ScriptedTransport(listOf(DevicePollOutcome.Approved("", 60, emptyList()))),
            monoNowMillis = { 0L }, sleep = { }, wallClockMillis = { 0L },
        )
        val result = poller.await(request)
        assertTrue(result is DeviceAuthorizationResult.Failed)
    }
}
