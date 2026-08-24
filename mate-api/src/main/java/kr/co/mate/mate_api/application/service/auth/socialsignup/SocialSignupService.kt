package kr.co.mate.mate_api.application.service.auth.socialsignup

import kr.co.mate.mate_api.application.port.input.auth.SignupResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.GetCurrentSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.RequiredAgreementResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupCurrentResult
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditEvent
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationAuditPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionRecord
import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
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
    private val clock: Clock,
    private val auditPort: AuthenticationAuditPort = AuthenticationAuditPort.NO_OP,
) : GetCurrentSocialSignupUseCase,
    CompleteSocialSignupUseCase {
    /** 유효한 PENDING cookie의 Google profile과 DB current required 약관을 조회한다. */
    override fun getCurrent(signupToken: String?): SocialSignupCurrentResult {
        val tokenDigest = digestRequiredToken(signupToken)
        val record = signupPort.findByTokenDigest(tokenDigest) ?: throw invalidTerminal()
        requireUsable(record, OffsetDateTime.now(clock))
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
        val tokenDigest = digestRequiredToken(command.signupToken)
        val preliminary = signupPort.findByTokenDigest(tokenDigest) ?: throw invalidTerminal()
        requireUsable(preliminary, OffsetDateTime.now(clock))
        val profile =
            SocialSignupProfile.of(
                command.name,
                command.birthDate,
                command.mobilePhone,
                LocalDate.now(clock),
            )
        val sessionId = UUID.randomUUID()
        val refreshToken = secrets.generateRefreshToken(sessionId)
        val result =
            transactions.complete(
                PreparedSocialSignup(
                    tokenDigest,
                    profile,
                    command.agreementAcceptances,
                    sessionId,
                    refreshToken,
                ),
            )
        auditPort.record(AuthenticationAuditEvent.SignupCompleted(result.accountId, result.loginSessionId))
        return result
    }

    /** null·형식 오류 cookie를 같은 terminal 오류로 바꾸고 원문은 예외나 로그에 넣지 않는다. */
    private fun digestRequiredToken(signupToken: String?): String {
        val raw = signupToken ?: throw invalidTerminal()
        return try {
            secrets.digestSocialSignupToken(raw)
        } catch (_: MateException) {
            throw invalidTerminal()
        }
    }

    /** 가입 거래가 PENDING이고 발급 이후·만료 이전인지 검증한다. */
    private fun requireUsable(
        record: SocialSignupTransactionRecord,
        now: OffsetDateTime,
    ) {
        if (record.status != SocialSignupStatus.PENDING || record.tokenDigest.isNullOrBlank() || now.isBefore(record.issuedAt)) {
            throw invalidTerminal()
        }
        if (!now.isBefore(record.expiresAt)) {
            throw SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_EXPIRED)
        }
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
