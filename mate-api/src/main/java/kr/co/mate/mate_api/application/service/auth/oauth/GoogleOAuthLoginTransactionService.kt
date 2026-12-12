package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthenticatedAccountCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityAuthenticationCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.SocialIdentityPort
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.socialsignup.SocialSignupTransactionPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** 검증된 공급자 identity에 대해 기존 회원의 완료 대기 또는 신규 가입 후보를 원자적으로 저장한다. */
@Service
class GoogleOAuthLoginTransactionService(
    private val authorizationPort: OAuthAuthorizationTransactionPort,
    private val identityPort: SocialIdentityPort,
    private val accountPort: AccountPort,
    private val socialSignupPort: SocialSignupTransactionPort,
    private val properties: AuthenticationProperties,
    private val clock: Clock,
) {
    /**
     * 공급자와 사용자 식별자로 기존 회원을 확인하거나 가입 후보를 저장한다. 세션은 완료 API가 발급한다.
     * @param transactionId 브라우저 검증을 마치고 CLAIMED가 된 로그인 시도 ID
     * @param identity 공급자 ID Token 검증으로 확인한 사용자 정보. 이메일로 기존 회원을 연결하지 않는다.
     * @return 기존 회원의 완료 요청 기한, 신규 가입 기한 또는 가입·계정 상태 오류
     * @throws MateException 시도가 처리 중이 아니거나 인증 결과를 원자적으로 저장하지 못한 경우
     */
    @Transactional
    fun complete(
        transactionId: UUID,
        identity: GoogleOAuthIdentity,
        provider: SocialAuthProvider = SocialAuthProvider.GOOGLE,
    ): GoogleOAuthLoginTransactionOutcome {
        // 콜백이 처리 중인 시도를 잠근 뒤, 가입 완료와 충돌하지 않도록 가입 후보부터 정리한다.
        val authorization =
            authorizationPort.findByIdForUpdate(transactionId)
                ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 요청을 찾을 수 없습니다.")
        if (authorization.provider != provider || authorization.status != OAuthAuthorizationStatus.CLAIMED) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 요청이 완료 가능한 상태가 아닙니다.")
        }
        val transactionNow = OffsetDateTime.now(clock)
        replacePendingSignup(provider, identity, transactionNow)
        val storedIdentity = identityPort.findByProviderAndSubject(provider, identity.subject)
        if (storedIdentity == null) {
            // 공급자가 확인한 가입 후보에 같은 시도 ID·쿠키 검증값·시작 프론트를 연결한다.
            val verifiedEmail = identity.verifiedEmail
            if (verifiedEmail == null) {
                failAuthorization(transactionId, transactionNow)
                return GoogleOAuthLoginTransactionOutcome.VerifiedEmailRequired
            }
            // 같은 이메일의 다른 공급자 계정이 있어도 연결하지 않고 이 공급자 identity로 별도 계정을 만든다.
            val expiresAt = transactionNow.plus(properties.socialSignupValidity)
            val inserted =
                socialSignupPort.insertIfAbsent(
                    SocialSignupTransactionInsertCommand(
                        id = transactionId,
                        provider = provider,
                        subject = identity.subject,
                        tokenDigest = authorization.browserBindingDigest,
                        verifiedEmail = verifiedEmail,
                        suggestedName = normalizeSuggestedName(identity.suggestedName),
                        profileImageUrl = normalizeProfileImageUrl(identity.profileImageUrl),
                        returnTo = authorization.returnTo,
                        returnOrigin = authorization.returnOrigin,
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

        // 기존 회원의 현재 상태를 잠금 아래에서 확인하고 외부 인증 이력을 갱신한다.
        val account =
            accountPort.findByIdForUpdate(storedIdentity.accountId)
                ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "소셜 identity의 Account를 찾을 수 없습니다.")
        if (account.status != AccountStatus.ACTIVE || account.deletedAt != null) {
            if (!authorizationPort.markFailed(transactionId, transactionNow)) {
                throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "비활성 Account의 OAuth 요청을 종료하지 못했습니다.")
            }
            return GoogleOAuthLoginTransactionOutcome.AccountNotActive
        }
        if (!identityPort.updateAfterAuthentication(
                SocialIdentityAuthenticationCommand(storedIdentity.id, transactionNow, identity.verifiedEmail),
            )
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "소셜 identity 인증 결과를 갱신하지 못했습니다.")
        }
        // 인증된 회원만 저장한다. 기존 로그인 세션 교체는 브라우저가 완료를 요청했을 때 수행한다.
        val completionExpiresAt = transactionNow.plus(properties.oauthSessionCompletionValidity)
        if (!authorizationPort.markAuthenticated(
                OAuthAuthenticatedAccountCommand(transactionId, account.id, transactionNow, completionExpiresAt),
            )
        ) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 인증 결과를 저장하지 못했습니다.")
        }
        return GoogleOAuthLoginTransactionOutcome.ExistingAccount(account.id, completionExpiresAt)
    }

    /** 가입 완료와 callback이 경합해도 subject 잠금 뒤 identity를 다시 읽도록 이전 PENDING을 먼저 종료한다. */
    private fun replacePendingSignup(
        provider: SocialAuthProvider,
        identity: GoogleOAuthIdentity,
        replacedAt: OffsetDateTime,
    ) {
        socialSignupPort.findPendingByProviderAndSubjectForUpdate(provider, identity.subject)?.let { pending ->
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

    /** 서명된 공급자 profile이라도 HTTPS absolute URL만 가입 거래에 보존한다. */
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

/** 기존 회원의 인증 결과 저장, 신규 가입 후보, 비활성 회원을 트랜잭션 결과로 구분한다. */
sealed interface GoogleOAuthLoginTransactionOutcome {
    data class ExistingAccount(
        val accountId: Long,
        val completionExpiresAt: OffsetDateTime,
    ) : GoogleOAuthLoginTransactionOutcome

    data class NewAccount(
        val expiresAt: OffsetDateTime,
    ) : GoogleOAuthLoginTransactionOutcome

    data object VerifiedEmailRequired : GoogleOAuthLoginTransactionOutcome

    data object SignupTicketConflict : GoogleOAuthLoginTransactionOutcome

    data object AccountNotActive : GoogleOAuthLoginTransactionOutcome
}
