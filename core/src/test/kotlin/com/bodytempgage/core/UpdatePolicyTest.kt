package com.bodytempgage.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdatePolicyTest {

    @Test
    fun `parses tags and version names`() {
        assertEquals(AppVersion(listOf(1, 2, 3)), AppVersion.parse("v1.2.3"))
        assertEquals(AppVersion(listOf(1, 3, 0)), AppVersion.parse("1.3.0-beta1"))
        assertEquals(AppVersion(listOf(1, 0)), AppVersion.parse("1.0"))
        assertNull(AppVersion.parse("latest"))
        assertNull(AppVersion.parse(""))
    }

    @Test
    fun `compares numerically and pads missing parts`() {
        assertTrue(AppVersion.parse("1.10.0")!! > AppVersion.parse("1.9.9")!!)
        assertEquals(0, AppVersion.parse("1.0")!!.compareTo(AppVersion.parse("1.0.0")!!))
    }

    @Test
    fun `offers only newer versions`() {
        assertTrue(UpdatePolicy.shouldOffer("v1.1.0", "1.0.0", null, 0, 1_000))
        assertFalse(UpdatePolicy.shouldOffer("v1.0.0", "1.0.0", null, 0, 1_000))
        assertFalse(UpdatePolicy.shouldOffer("v0.9.0", "1.0.0", null, 0, 1_000))
    }

    @Test
    fun `skipped version is not offered but a newer one is`() {
        assertFalse(UpdatePolicy.shouldOffer("v1.1.0", "1.0.0", "1.1.0", 0, 1_000))
        assertTrue(UpdatePolicy.shouldOffer("v1.2.0", "1.0.0", "1.1.0", 0, 1_000))
    }

    @Test
    fun `later hides the prompt until the snooze ends`() {
        assertFalse(UpdatePolicy.shouldOffer("v1.1.0", "1.0.0", null, 5_000, 1_000))
        assertTrue(UpdatePolicy.shouldOffer("v1.1.0", "1.0.0", null, 5_000, 5_000))
    }

    @Test
    fun `manual check ignores skip and snooze`() {
        assertTrue(UpdatePolicy.shouldOffer("v1.1.0", "1.0.0", "1.1.0", 9_999, 1_000, manual = true))
    }

    @Test
    fun `watch version codes follow the release workflow`() {
        assertEquals(110_203L, AppVersion.parse("v1.2.3")!!.wearVersionCode())
        assertEquals(AppVersion(listOf(1, 2, 3)), AppVersion.fromWearVersionCode(110_203L))
        assertNull(AppVersion.fromWearVersionCode(10_203L))
    }
}
