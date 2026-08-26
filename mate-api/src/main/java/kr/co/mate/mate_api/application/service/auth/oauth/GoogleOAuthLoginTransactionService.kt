package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.result.GeneratedRefreshToken
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssueResult
import kr.co.mate.mate_api.application.service.auth.BrowserLoginSessionIssuer
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 검증된 Google subject를 기존 Account에 연결해 identity 시각·WEB session·OAuth 완료를 원자적으로 확정한다. */
@Service
class GoogleOAuthLoginTransactionService(
    private val authorizationPort: OAuthAuthorizationTransactionPort,
    private val identityPort: SocialIdentityPort,
    private val accountPort: AccountPort,
    private val browserSessionIssuer: BrowserLoginSessionIssuer,
    private val socialSignupPort: SocialSignupTransactionPort,
    private val properties: kr.co.mate.mate_api.global.config.properties.AuthenticationProperties,
    private val clock: Clock,
) {
    /** email을 조회 조건으로 사용하지 않고 provider subject만으로 기존 회원과 신규 가입 후보를 나눈다. */
    @Transactional
    fun complete(
        transactionId: UUID,
        identity: GoogleOAuthIdentity,
        sessionId: UUID,
        refreshToken: GeneratedRefreshToken,
        socialSignupTransactionId: UUID,
        socialSignupTokenDigest: String,
    ): GoogleOAuthLoginTransactionOutcome {
        val authorization =
            authorizationPort.findByIdForUpdate(transactionId)
                ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 요청을 찾을 수 없습니다.")
        if (authorization.provider != SocialAuthProvider.GOOGLE || authorization.status != OAuthAuthorizationStatus.CLAIMED) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 요청이 완료 가능한 상태가 아닙니다.")
        }
        val transactionNow = OffsetDateTime.now(clock)
        replacePendingSignup(identity, transactionNow)
        val storedIdentity = identityPort.findByProviderAndSubject(SocialAuthProvider.GOOGLE, identity.subject)
        if (storedIdentity == null) {
            val verifiedEmail = identity.verifiedEmail
            if (verifiedEmail == null) {
                failAuthorization(transactionId, transactionNow)
                return GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired
            }
            val expiresAt = transactionNow.plus(properties.socialSignupValidity)
            val inserted =
                socialSignupPort.insertIfAbsent(
                    SocialSignupTransactionInsertCommand(
                        id = socialSignupTransactionId,
                        provider = SocialAuthProvider.GOOGLE,
                        subject = identity.subject,
                        tokenDigest = socialSignupTokenDigest,
                        verifiedEmail = verifiedEmail,
                        suggestedName = normalizeSuggestedName(identity.suggestedName),
                        profileImageUrl = normalizeProfileImageUrl(identity.profileImageUrl),
                        returnTo = authorization.returnTo,
                        issuedAt = transactionNow,
                        expiresAt = expiresAt,
                    ),
                )
            if (inserted == null) {
                failAuthorization(transactionId, transactionNow)
                return GoogleOAuthLoginTransactionOutcome.SignupTicketConflict
            }
            completeAuthorization(transactionId, transactionNow)
            return GoogleOAuthLoginTransactionOutcome.NewAccount(expiresAt)
        }

        val account =
            accountPort.findByIdForUpdate(storedIdentity.accountId)
                ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "소셜 identity의 Account를 찾을 수 없습니다.")
        if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) {
            if (!authorizationPort.markFailed(transactionId, transactionNow)) {
                throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "비활성 Account의 OAuth 요청을 종료하지 못했습니다.")
            }
            return GoogleOAuthLoginTransactionOutcome.AccountNotActive
        }
        val session = browserSessionIssuer.issue(account.id, sessionId, refreshToken, transactionNow)
        if (!identityPort.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(storedIdentity.id, transactionNow, identity.verifiedEmail),
            )
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "소셜 identity 인증 결과를 갱신하지 못했습니다.")
        }
        completeAuthorization(transactionId, transactionNow)
        return GoogleOAuthLoginTransactionOutcome.ExistingAccount(account.id, session)
    }

    /** 가입 완료와 callback이 경합해도 subject 잠금 뒤 identity를 다시 읽도록 이전 PENDING을 먼저 종료한다. */
    private fun replacePendingSignup(
        identity: GoogleOAuthIdentity,
        replacedAt: OffsetDateTime,
    ) {
        socialSignupPort.findPendingByProviderAndSubjectForUpdate(SocialAuthProvider.GOOGLE, identity.subject)?.let { pending ->
            if (!socialSignupPort.markReplaced(
                    pending.id,
                    SocialSignupFailureReason.REPLACED_BY_NEW_AUTHORIZATION,
                    replacedAt,
                )
            ) {
                throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "기존 소셜 가입 거래를 교체하지 못했습니다.")
            }
        }
    }

    /** 신규 가입 후보 profile은 화면 제안에 안전한 범위만 저장하고 나머지는 누락으로 취급한다. */
    private fun normalizeSuggestedName(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 && it.none(Char::isISOControl) }

    /** 서명된 Google profile이라도 HTTPS absolute URL만 가입 거래에 보존한다. */
    private fun normalizeProfileImageUrl(value: String?): String? =
        value
            ?.trim()
            ?.takeIf { it.length <= 2048 && it.none(Char::isISOControl) }
            ?.takeIf { candidate ->
                runCatching { URI(candidate) }
                    .getOrNull()
                    ?.let { it.isAbsolute && it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
                    ?: false
            }

    /** CLAIMED OAuth 요청을 같은 transaction에서 실패 terminal 상태로 전이한다. */
    private fun failAuthorization(
        transactionId: UUID,
        failedAt: OffsetDateTime,
    ) {
        if (!authorizationPort.markFailed(transactionId, failedAt)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 요청 실패 상태를 저장하지 못했습니다.")
        }
    }

    /** CLAIMED 요청이 정확히 한 번만 COMPLETED로 전이됐는지 확인한다. */
    private fun completeAuthorization(
        transactionId: UUID,
        completedAt: OffsetDateTime,
    ) {
        if (!authorizationPort.markCompleted(transactionId, completedAt)) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 요청 완료 상태를 저장하지 못했습니다.")
        }
    }
}

/** 기존 Account session 발급, 신규 가입 후보, 비활성 Account를 transaction 결과로 구분한다. */
sealed interface GoogleOAuthLoginTransactionOutcome {
    data class ExistingAccount(
        val accountId: Long,
        val session: BrowserLoginSessionIssueResult,
    ) : GoogleOAuthLoginTransactionOutcome

    data class NewAccount(
        val expiresAt: OffsetDateTime,
    ) : GoogleOAuthLoginTransactionOutcome

    data object VerifiedEmailRequired : GoogleOAuthLoginTransactionOutcome

    data object SignupTicketConflict : GoogleOAuthLoginTransactionOutcome

    data object AccountNotActive : GoogleOAuthLoginTransactionOutcome
}
