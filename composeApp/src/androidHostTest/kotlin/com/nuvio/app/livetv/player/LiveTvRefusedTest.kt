package com.nuvio.app.livetv.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvRefusedTest {
    @Test
    fun onlyARefusedOrMissingLinkAsksForANewOne() {
        listOf(401, 403, 404, 410).forEach { assertTrue(LiveTvRefused.linkMayBeOld(it), "$it") }
        listOf(null, 200, 429, 458, 500, 503).forEach { assertFalse(LiveTvRefused.linkMayBeOld(it), "$it") }
    }
}
