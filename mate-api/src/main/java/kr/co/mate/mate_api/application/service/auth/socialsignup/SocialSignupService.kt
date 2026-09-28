package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.GetCurrentSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.RequiredAgreementResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupAttemptCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupCurrentResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.auth.vo.SocialSignupProfile
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** DB 잠금 밖에서 가입 cookie·사용자 profile을 검증하고 가입 완료 transaction을 준비한다. */
@Service
class SocialSignupService(
    private val signupPort: SocialSignupTransactionPort,
    private val agreementTermPort: AgreementTermPort,
    private val secrets: AuthenticationSecretPort,
    private val transactions: SocialSignupTransactionService,
    private val attemptPolicy: SocialSignupAttemptPolicy,
    private val clock: Clock,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : GetCurrentSocialSignupUseCase,
    CompleteSocialSignupUseCase {
    /** 유효한 PENDING cookie의 Google profile과 DB current required 약관을 조회한다. */
    override fun getCurrent(command: SocialSignupAttemptCommand): SocialSignupCurrentResult {
        // 화면의 시도와 브라우저를 확인한 다음 해당 Google 프로필과 현재 약관만 노출한다.
        val digest = attemptPolicy.digest(command.browserBinding)
        val record = signupPort.findById(command.flowId) ?: throw invalidTerminal()
        attemptPolicy.requireUsable(record, command.flowId, digest, command.requestOrigin, OffsetDateTime.now(clock))
        val terms = requireCompleteAgreementCatalog(agreementTermPort.findCurrentRequired())
        return SocialSignupCurrentResult(
            verifiedEmail = record.verifiedEmail,
            suggestedName = record.suggestedName,
            profileImageUrl = record.profileImageUrl,
            expiresAt = record.expiresAt,
            requiredAgreements = terms.map { RequiredAgreementResult(it.code, it.version, it.title) },
        )
    }

    /** profile을 domain 값으로 바꾸고 session credential을 만든 뒤 짧은 완료 transaction을 호출한다. */
    override fun complete(command: CompleteSocialSignupCommand): SignupResult {
        // 가입 화면의 시도와 쿠키를 먼저 검증해 다른 후보의 프로필로 가입하지 못하게 한다.
        val attempt = command.attempt
        val digest = attemptPolicy.digest(attempt.browserBinding)
        val preliminary = signupPort.findById(attempt.flowId) ?: throw invalidTerminal()
        attemptPolicy.requireUsable(preliminary, attempt.flowId, digest, attempt.requestOrigin, OffsetDateTime.now(clock))
        val profile =
            SocialSignupProfile.of(
                command.name,
                command.birthDate,
                command.mobilePhone,
                LocalDate.now(clock),
            )
        // DB 잠금 밖에서 새 인증값을 준비하고, 잠금 안의 재검증·가입 저장에 넘긴다.
        val sessionId = UUID.randomUUID()
        val refreshToken = secrets.generateRefreshToken(sessionId)
        val result =
            transactions.complete(
                PreparedSocialSignup(
                    attempt.flowId,
                    attempt.requestOrigin,
                    digest,
                    profile,
                    command.agreementAcceptances,
                    sessionId,
                    refreshToken,
                ),
            )
        auditPort.record(AuthenticationAuditEvent.SignupCompleted(result.accountId, result.loginSessionId))
        return result
    }

    /** 필수 약관 catalog가 승인된 두 코드의 current row를 정확히 하나씩 제공하는지 확인한다. */
    private fun requireCompleteAgreementCatalog(
        terms: List<kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermRecord>,
    ): List<kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermRecord> {
        if (terms.map { it.code }.toSet() != AgreementCode.entries.toSet() || terms.size != AgreementCode.entries.size) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "현재 필수 약관 catalog가 완전하지 않습니다.")
        }
        return terms
    }

    /** 현재 브라우저에서 재사용할 수 없는 가입 cookie 오류를 만든다. */
    private fun invalidTerminal(): SocialSignupTerminalException =
        SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
}
