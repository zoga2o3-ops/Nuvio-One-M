package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OrientationClaimsTest {
    private val free = -1
    private val portrait = 1
    private val landscape = 6

    @Test
    fun leavingTheWatchPageAfterFullScreenDoesNotBringLandscapeBack() {
        val claims = OrientationClaims()
        assertEquals(landscape, claims.claim("player", landscape, free))
        // The watch page is back before the player has finished leaving.
        assertEquals(portrait, claims.claim("watch", portrait, landscape))
        assertEquals(portrait, claims.release("player"))
        // Going to Music, whichever of the two comes first.
        assertEquals(portrait, claims.claim("music", portrait, portrait))
        assertEquals(portrait, claims.release("watch"))
        assertEquals(free, claims.release("music"))
    }

    @Test
    fun theFullScreenPlayerTurnsOverAPageThatIsStillLeaving() {
        val claims = OrientationClaims()
        claims.claim("watch", portrait, free)
        assertEquals(landscape, claims.claim("player", landscape, portrait))
        assertEquals(landscape, claims.release("watch"))
        assertEquals(free, claims.release("player"))
        assertNull(claims.release("player"))
    }

    @Test
    fun askingAgainKeepsItsPlace() {
        val claims = OrientationClaims()
        claims.claim("player", landscape, free)
        claims.claim("watch", portrait, landscape)
        assertEquals(portrait, claims.claim("player", landscape, portrait))
    }
}
