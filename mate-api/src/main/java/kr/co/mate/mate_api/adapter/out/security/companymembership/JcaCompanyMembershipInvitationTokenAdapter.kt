package kr.co.mate.mate_api.adapter.out.security.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.CompanyMembershipInvitationTokenPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.GeneratedCompanyMembershipInvitationHandoff
import kr.co.mate.mate_api.application.port.out.companymembership.membershipinvitation.GeneratedCompanyMembershipInvitationToken
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** 추측하기 어려운 256-bit 비밀값을 만들고 초대용과 이어보기용을 구분한 되돌릴 수 없는 비교값을 DB에 넘긴다. */
@Component
class JcaCompanyMembershipInvitationTokenAdapter(
    private val secureRandom: SecureRandom,
) : CompanyMembershipInvitationTokenPort {
    override fun generateInvitationToken(): GeneratedCompanyMembershipInvitationToken {
        val raw = randomToken()
        return GeneratedCompanyMembershipInvitationToken(raw, digest(INVITATION_MARKER, raw))
    }

    override fun digestInvitationToken(rawToken: String): String = digest(INVITATION_MARKER, rawToken)

    override fun generateHandoffToken(): GeneratedCompanyMembershipInvitationHandoff {
        val raw = randomToken()
        return GeneratedCompanyMembershipInvitationHandoff(raw, digest(HANDOFF_MARKER, raw))
    }

    override fun digestHandoffToken(rawToken: String): String = digest(HANDOFF_MARKER, rawToken)

    private fun randomToken(): String =
        ByteArray(TOKEN_BYTES)
            .also(secureRandom::nextBytes)
            .let(Base64.getUrlEncoder().withoutPadding()::encodeToString)

    private fun digest(
        marker: String,
        raw: String,
    ): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest("$marker\u0000$raw".toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TOKEN_BYTES = 32
        const val INVITATION_MARKER = "company-membership-invitation"
        const val HANDOFF_MARKER = "company-membership-invitation-handoff"
    }
}
