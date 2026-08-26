package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.AuthenticationAccessToken
import kr.co.mate.mate_api.application.port.input.auth.BrowserRefreshToken
import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.AgreementAcceptanceCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptanceInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementAcceptancePort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssuer
import kr.co.mate.mate_api.domain.account.entity.Account
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSignupProfile
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** ticket 잠금부터 Account·identity·약관·session 생성과 ticket 소비를 한 transaction으로 확정한다. */
@Service
class SocialSignupTransactionService(
    private val signupPort: SocialSignupTransactionPort,
    private val agreementTermPort: AgreementTermPort,
    private val agreementAcceptancePort: AgreementAcceptancePort,
    private val accountPort: AccountPort,
    private val identityPort: SocialIdentityPort,
    private val browserSessionIssuer: BrowserLoginSessionIssuer,
    private val accessTokenIssuerPort: AccessTokenIssuerPort,
    private val clock: Clock,
) {
    /** 재검증된 current 약관과 함께 모든 가입 저장을 원자적으로 완료한다. */
    @Transactional
    fun complete(prepared: PreparedSocialSignup): SignupResult {
        val transactionNow = OffsetDateTime.now(clock)
        val ticket = signupPort.findByTokenDigestForUpdate(prepared.tokenDigest) ?: throw invalidTerminal()
        requireUsable(ticket, transactionNow)
        val currentTerms = agreementTermPort.findCurrentRequiredForShare()
        requireCurrentAgreementAcceptances(currentTerms, prepared.agreementAcceptances)
        if (identityPort.findByProviderAndSubject(ticket.provider, ticket.subject) != null) {
            throw identityConflict()
        }

        val account =
            Account(
                email = ticket.verifiedEmail,
                name = prepared.profile.name,
                birthDate = prepared.profile.birthDate,
                mobilePhone = prepared.profile.mobilePhone,
                profileImageUrl = ticket.profileImageUrl,
                emailVerifiedAt = ticket.issuedAt,
                status = AccountStatus.ACTIVE,
            )
        val saved =
            accountPort.insert(
                AccountInsertCommand(
                    email = account.email,
                    name = account.name,
                    mobilePhone = account.mobilePhone,
                    profileImageUrl = account.profileImageUrl,
                    emailVerifiedAt = account.emailVerifiedAt,
                    twoFactorEnabled = account.twoFactorEnabled,
                    status = account.status,
                    createdAt = transactionNow,
                    birthDate = account.birthDate,
                ),
            )
        if (!identityPort.insertIfAbsent(
                SocialIdentityInsertCommand(
                    saved.id,
                    ticket.provider,
                    ticket.subject,
                    transactionNow,
                    ticket.verifiedEmail,
                    ticket.issuedAt,
                ),
            )
        ) {
            throw identityConflict()
        }
        agreementAcceptancePort.insertAll(
            currentTerms.map { term ->
                AgreementAcceptanceInsertCommand(saved.id, term.code, term.version, transactionNow)
            },
        )
        val session = browserSessionIssuer.issue(saved.id, prepared.sessionId, prepared.refreshToken, transactionNow)
        val accessToken = accessTokenIssuerPort.issue(AccessTokenIssueCommand(saved.id, prepared.sessionId, transactionNow))
        if (!signupPort.markConsumed(ticket.id, transactionNow)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "소셜 가입 거래를 소비하지 못했습니다.")
        }
        return SignupResult(
            accountId = saved.id,
            email = saved.email,
            loginSessionId = session.sessionId,
            accessToken = AuthenticationAccessToken(accessToken.value, accessToken.expiresAt),
            refreshToken = BrowserRefreshToken(session.refreshToken.sessionId, session.refreshToken.value),
            refreshExpiresAt = session.refreshExpiresAt,
        )
    }

    /** 잠근 ticket이 PENDING이며 아직 만료되지 않았는지 다시 검증한다. */
    private fun requireUsable(
        ticket: SocialSignupTransactionRecord,
        now: OffsetDateTime,
    ) {
        if (ticket.status != SocialSignupStatus.PENDING || ticket.tokenDigest.isNullOrBlank() || now.isBefore(ticket.issuedAt)) {
            throw invalidTerminal()
        }
        if (!now.isBefore(ticket.expiresAt)) {
            throw SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)
        }
    }

    /** 제출한 code·version이 DB current required 약관과 중복 없이 정확히 일치하는지 확인한다. */
    private fun requireCurrentAgreementAcceptances(
        currentTerms: List<kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermRecord>,
        submitted: List<AgreementAcceptanceCommand>,
    ) {
        val expected = currentTerms.map { it.code to it.version }
        val actual = submitted.map { it.code to it.version }
        val catalogComplete =
            currentTerms.size == AgreementCode.entries.size && currentTerms.map { it.code }.toSet() == AgreementCode.entries.toSet()
        if (!catalogComplete) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "현재 필수 약관 catalog가 완전하지 않습니다.")
        }
        if (actual.size != actual.toSet().size || actual.toSet() != expected.toSet()) {
            throw MateException(AuthenticationErrorCode.SOCIAL_SIGNUP_AGREEMENT_MISMATCH)
        }
    }

    /** 현재 브라우저에서 재사용할 수 없는 ticket 오류를 만든다. */
    private fun invalidTerminal(): SocialSignupTerminalException =
        SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)

    /** 이미 연결된 provider subject로 인해 가입을 끝낼 수 없는 terminal conflict를 만든다. */
    private fun identityConflict(): SocialSignupTerminalException =
        SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_IDENTITY_ALREADY_REGISTERED)
}

/** transaction 밖에서 검증·생성한 profile, 약관 입력과 session credential을 비노출 상태로 전달한다. */
class PreparedSocialSignup(
    val tokenDigest: String,
    val profile: SocialSignupProfile,
    val agreementAcceptances: List<AgreementAcceptanceCommand>,
    val sessionId: UUID,
    val refreshToken: GeneratedRefreshToken,
) {
    /** ticket digest, profile과 refresh credential이 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "PreparedSocialSignup(sessionId=$sessionId, secrets=[REDACTED], profile=[REDACTED])"
}
