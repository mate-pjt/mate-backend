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
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermRecord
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
    private val attemptPolicy: SocialSignupAttemptPolicy,
) {
    /**
     * 가입 행 잠금 뒤 시도·쿠키·Origin과 현재 약관을 다시 확인하고 모든 가입 저장을 확정한다.
     * @param prepared 가입 시도 확인값·프로필·약관 동의와 아직 저장하지 않은 새 세션
     * @return 원자적으로 가입을 마친 회원과 access·refresh 인증 정보
     * @throws SocialSignupTerminalException 잠금 뒤 가입 시도가 유효하지 않거나 Google 계정이 이미 연결된 경우
     * @throws MateException Origin·약관 검증 실패 또는 저장 불변식 위반. 이 경우 모든 가입 저장을 롤백한다.
     */
    @Transactional
    fun complete(prepared: PreparedSocialSignup): SignupResult {
        // 같은 시도 완료와 같은 Google 계정의 새 콜백이 가입 행 잠금을 공유한다.
        val ticket = signupPort.findByIdForUpdate(prepared.flowId) ?: throw invalidTerminal()
        requireAttempt(ticket, prepared, OffsetDateTime.now(clock))
        val currentTerms = agreementTermPort.findCurrentRequiredForShare()
        requireCurrentAgreementAcceptances(currentTerms, prepared.agreementAcceptances)
        if (identityPort.findByProviderAndSubject(ticket.provider, ticket.subject) != null) {
            throw identityConflict()
        }

        // 가입·약관 잠금을 기다리는 동안 만료될 수 있어 저장 직전 시각으로 다시 확인한다.
        val transactionNow = OffsetDateTime.now(clock)
        requireAttempt(ticket, prepared, transactionNow)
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
        // 회원·Google 연결·약관과 세션·시도 소비를 함께 커밋해 실패 시 부분 가입을 남기지 않는다.
        val session = browserSessionIssuer.issue(saved.id, prepared.sessionId, prepared.refreshToken, transactionNow)
        val accessToken = accessTokenIssuerPort.issue(AccessTokenIssueCommand(saved.id, prepared.sessionId, transactionNow))
        if (!signupPort.markConsumed(ticket.id, transactionNow)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "소셜 가입 거래를 소비하지 못했습니다.")
        }
        return SignupResult(
            accountId = saved.id,
            email = saved.email,
            nickname = saved.name,
            loginSessionId = session.sessionId,
            accessToken = AuthenticationAccessToken(accessToken.value, accessToken.expiresAt),
            refreshToken = BrowserRefreshToken(session.refreshToken.sessionId, session.refreshToken.value),
            refreshExpiresAt = session.refreshExpiresAt,
        )
    }

    /** 잠금 안에서도 조회 때와 동일한 시도·쿠키·Origin·기한 정책을 적용한다. */
    private fun requireAttempt(
        ticket: SocialSignupTransactionRecord,
        prepared: PreparedSocialSignup,
        now: OffsetDateTime,
    ) = attemptPolicy.requireUsable(ticket, prepared.flowId, prepared.browserBindingDigest, prepared.requestOrigin, now)

    /** 제출한 code·version이 DB current required 약관과 중복 없이 정확히 일치하는지 확인한다. */
    private fun requireCurrentAgreementAcceptances(
        currentTerms: List<AgreementTermRecord>,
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
    val flowId: UUID,
    val requestOrigin: String,
    val browserBindingDigest: String,
    val profile: SocialSignupProfile,
    val agreementAcceptances: List<AgreementAcceptanceCommand>,
    val sessionId: UUID,
    val refreshToken: GeneratedRefreshToken,
) {
    /** @return 시도 쿠키 검증값·프로필·refresh 원문을 숨긴 세션 식별 정보 */
    override fun toString(): String = "PreparedSocialSignup(sessionId=$sessionId, secrets=[REDACTED], profile=[REDACTED])"
}
