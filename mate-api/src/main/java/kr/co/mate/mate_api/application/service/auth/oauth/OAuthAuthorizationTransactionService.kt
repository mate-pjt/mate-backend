package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** OAuth 요청 생성·claim·실패 처리를 짧고 서로 독립적인 DB transaction으로 확정한다. */
@Service
class OAuthAuthorizationTransactionService(
    private val port: OAuthAuthorizationTransactionPort,
    private val secrets: OAuthSecretPort,
    private val clock: Clock,
) {
    /** 외부 이동 전에 PENDING OAuth 요청을 저장한다. */
    @Transactional
    fun create(command: OAuthAuthorizationInsertCommand): OAuthAuthorizationRecord = port.insert(command)

    /** state와 브라우저 cookie가 모두 일치하는 미사용 요청만 claim하고 PKCE 암호문을 DB에서 제거한다. */
    @Transactional
    fun claim(
        stateDigest: String,
        browserBindingDigest: String,
    ): ClaimedOAuthAuthorization {
        val stored =
            port.findByStateDigestForUpdate(stateDigest)
                ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        if (stored.provider != SocialAuthProvider.GOOGLE || stored.status != OAuthAuthorizationStatus.PENDING) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        val now = OffsetDateTime.now(clock)
        if (stored.expiresAt <= now) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_EXPIRED)
        }
        if (!secrets.matchesDigest(browserBindingDigest, stored.browserBindingDigest)) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        val encryptedVerifier =
            stored.encryptedPkceVerifier
                ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        if (!port.markClaimed(stored.id, now)) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        return ClaimedOAuthAuthorization(stored.id, stored.nonceDigest, encryptedVerifier, stored.returnTo)
    }

    /** 외부 검증 이후 실패한 CLAIMED 요청을 terminal 상태로 전환하되 이미 끝난 요청은 바꾸지 않는다. */
    @Transactional
    fun fail(transactionId: UUID) {
        val stored = port.findByIdForUpdate(transactionId) ?: return
        if (stored.status == OAuthAuthorizationStatus.CLAIMED) {
            val changed = port.markFailed(transactionId, OffsetDateTime.now(clock))
            if (!changed) {
                throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "OAuth 실패 상태를 저장하지 못했습니다.")
            }
        }
    }
}

/** claim과 동시에 DB에서 제거한 PKCE 암호문과 후속 검증값을 안전하게 전달한다. */
class ClaimedOAuthAuthorization(
    val transactionId: UUID,
    val expectedNonceDigest: String,
    val encryptedPkceVerifier: String,
    val returnTo: String,
) {
    /** nonce digest와 PKCE 암호문이 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "ClaimedOAuthAuthorization(transactionId=$transactionId, returnTo=$returnTo, secrets=[REDACTED])"
}
