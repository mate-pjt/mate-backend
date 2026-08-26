package kr.co.mate.mate_api.adapter.out.security.companymembership

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.security.SecureRandom

class JcaCompanyMembershipInvitationTokenAdapterTest {
    private val adapter = JcaCompanyMembershipInvitationTokenAdapter(SecureRandom())

    @Test
    fun `invitation and handoff tokens use random raw values and domain separated digests`() {
        val invitation = adapter.generateInvitationToken()
        val second = adapter.generateInvitationToken()
        val handoff = adapter.generateHandoffToken()

        assertThat(invitation.raw).isNotEqualTo(second.raw)
        assertThat(invitation.digest).hasSize(64).matches("[0-9a-f]{64}")
        assertThat(adapter.digestInvitationToken(invitation.raw)).isEqualTo(invitation.digest)
        assertThat(adapter.digestHandoffToken(invitation.raw)).isNotEqualTo(invitation.digest)
        assertThat(adapter.digestHandoffToken(handoff.raw)).isEqualTo(handoff.digest)
        assertThat(invitation.toString()).doesNotContain(invitation.raw, invitation.digest)
        assertThat(handoff.toString()).doesNotContain(handoff.raw, handoff.digest)
    }
}
