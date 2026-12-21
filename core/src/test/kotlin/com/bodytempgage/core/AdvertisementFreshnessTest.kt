package com.bodytempgage.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdvertisementFreshnessTest {

    private val mac = "AA:BB:CC:DD:EE:FF"
    private val payload = byteArrayOf(1, 2, 3, 4, 50)

    @Test
    fun `advertisement received before the scan started is a replay`() {
        val f = AdvertisementFreshness()
        assertFalse(f.isFresh(mac, 1, payload, receivedAtMillis = 10_000L, scanStartedAtMillis = 20_000L))
        assertTrue(f.isFresh(mac, 1, payload, receivedAtMillis = 20_500L, scanStartedAtMillis = 20_000L))
    }

    @Test
    fun `changing frames stay fresh`() {
        val f = AdvertisementFreshness(repeatLimitMillis = 60_000L)
        repeat(100) { i ->
            assertTrue(f.isFresh(mac, i, payload, receivedAtMillis = i * 5_000L, scanStartedAtMillis = 0L))
        }
    }

    @Test
    fun `an unchanged frame stops counting after the repeat limit`() {
        val f = AdvertisementFreshness(repeatLimitMillis = 60_000L)
        assertTrue(f.isFresh(mac, 7, payload, 0L, 0L))
        assertTrue(f.isFresh(mac, 7, payload, 30_000L, 0L))
        assertFalse(f.isFresh(mac, 7, payload, 60_000L, 0L))
        assertFalse(f.isFresh(mac, 7, payload, 600_000L, 0L))
        // A new measurement is fresh again.
        assertTrue(f.isFresh(mac, 8, payload, 601_000L, 0L))
    }

    @Test
    fun `same counter with a different payload is a new frame`() {
        val f = AdvertisementFreshness(repeatLimitMillis = 60_000L)
        assertTrue(f.isFresh(mac, 7, payload, 0L, 0L))
        assertTrue(f.isFresh(mac, 7, byteArrayOf(9, 9, 9, 9, 50), 90_000L, 0L))
    }

    @Test
    fun `devices are tracked separately`() {
        val f = AdvertisementFreshness(repeatLimitMillis = 60_000L)
        assertTrue(f.isFresh(mac, 7, payload, 0L, 0L))
        assertTrue(f.isFresh("11:22:33:44:55:66", 7, payload, 90_000L, 0L))
    }
}
