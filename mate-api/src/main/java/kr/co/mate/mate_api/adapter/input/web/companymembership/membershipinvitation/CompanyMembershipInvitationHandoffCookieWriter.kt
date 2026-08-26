package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipinvitation

import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime

/** 로그인 뒤 같은 초대를 이어볼 비밀값을 JavaScript가 읽을 수 없고 초대 API에만 전송되는 15분 cookie로 만든다. */
@Component
class CompanyMembershipInvitationHandoffCookieWriter(
    private val properties: AuthenticationHttpProperties,
    private val clock: Clock,
) {
    fun write(
        rawHandoff: String,
        expiresAt: OffsetDateTime,
    ): ResponseCookie? {
        val remaining = Duration.between(OffsetDateTime.now(clock), expiresAt).seconds
        if (remaining <= 0) return null
        return cookie(rawHandoff, Duration.ofSeconds(remaining))
    }

    fun clear(): ResponseCookie = cookie("", Duration.ZERO)

    private fun cookie(
        value: String,
        maxAge: Duration,
    ): ResponseCookie =
        ResponseCookie
            .from(COOKIE_NAME, value)
            .httpOnly(true)
            .secure(properties.refreshCookieSecure)
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(maxAge)
            .build()

    companion object {
        const val COOKIE_NAME = "mate_company_invitation_handoff"
        const val COOKIE_PATH = "/api/v1/company-membership-invitations"
    }
}
