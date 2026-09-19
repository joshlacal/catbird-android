package blue.catbird.feature.profile.verification

import blue.catbird.data.repository.BadgeState
import blue.catbird.data.repository.VerificationRole
import blue.catbird.data.repository.badgeState
import blue.catbird.domain.model.VerificationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationStateTest {

    @Test
    fun `valid user verification shows badge when hideBadges is false`() {
        val state = VerificationState(verifiedStatus = "valid", trustedVerifierStatus = "none")
        val badge = badgeState(state, hideBadges = false)

        assertEquals(VerificationRole.DEFAULT, badge.role)
        assertTrue(badge.isVerified)
        assertTrue(badge.showBadge)
    }

    @Test
    fun `valid user verification suppresses badge when hideBadges is true`() {
        val state = VerificationState(verifiedStatus = "valid", trustedVerifierStatus = "none")
        val badge = badgeState(state, hideBadges = true)

        assertEquals(VerificationRole.DEFAULT, badge.role)
        assertTrue(badge.isVerified)
        assertFalse(badge.showBadge)
    }

    @Test
    fun `trusted verifier has verifier role and is verified`() {
        val state = VerificationState(verifiedStatus = "none", trustedVerifierStatus = "valid")
        val badge = badgeState(state, hideBadges = false)

        assertEquals(VerificationRole.VERIFIER, badge.role)
        assertTrue(badge.isVerified)
        assertTrue(badge.showBadge)
    }

    @Test
    fun `invalid trusted verifier status assigns verifier role but is not verified`() {
        val state = VerificationState(verifiedStatus = "invalid", trustedVerifierStatus = "invalid")
        val badge = badgeState(state, hideBadges = false)

        assertEquals(VerificationRole.VERIFIER, badge.role)
        assertFalse(badge.isVerified)
        assertFalse(badge.showBadge)
    }

    @Test
    fun `invalid user verification is not verified`() {
        val state = VerificationState(verifiedStatus = "invalid", trustedVerifierStatus = "none")
        val badge = badgeState(state, hideBadges = false)

        assertEquals(VerificationRole.DEFAULT, badge.role)
        assertFalse(badge.isVerified)
        assertFalse(badge.showBadge)
    }

    @Test
    fun `null verification state results in unverified default badge`() {
        val badge = badgeState(null, hideBadges = false)

        assertEquals(VerificationRole.DEFAULT, badge.role)
        assertFalse(badge.isVerified)
        assertFalse(badge.showBadge)
    }
}
