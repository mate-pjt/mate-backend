package kr.co.mate.mate_api.application.service.auth.oauth

import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationRecord
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthAuthorizationTransactionPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationPurpose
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

    /**
     * state로 찾은 로그인 시도와 그 ID의 브라우저 확인값을 검증한 뒤 처리 중 상태로 바꾼다.
     *
     * @param stateDigest Google이 돌려준 state 원문을 해시한 DB 조회용 값
     * @param browserBindings 로그인 시도 ID별 브라우저 확인용 원문 값. 조회한 시도의 ID에 해당하는 값만 검증한다.
     * @param purpose 이 콜백이 처리하는 로그인 종류. 다른 종류로 시작한 시도는 없는 시도처럼 거절한다.
     * @return 처리 권한을 확보한 시도의 ID, 복귀 정보와 Google 검증에 필요한 값
     * @throws MateException 시도가 없거나 목적이 다르거나 Google의 대기 중 시도가 아니거나,
     * 만료 시각에 도달했거나, 해당 ID의 확인값이 없거나 불일치하거나, 처리 상태를 확정하지 못한 경우
     */
    @Transactional
    fun claim(
        stateDigest: String,
        browserBindings: Map<UUID, String>,
        purpose: OAuthAuthorizationPurpose = OAuthAuthorizationPurpose.USER_LOGIN,
    ): ClaimedOAuthAuthorization {
        // 같은 시도의 콜백이 동시에 도착해도 하나만 처리할 수 있도록 조회한 행을 잠근다.
        val stored =
            port.findByStateDigestForUpdate(stateDigest)
                ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        val claimable =
            stored.provider == SocialAuthProvider.GOOGLE &&
                stored.purpose == purpose &&
                stored.status == OAuthAuthorizationStatus.PENDING
        if (!claimable) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        val now = OffsetDateTime.now(clock)
        if (stored.expiresAt <= now) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_EXPIRED)
        }

        // 쿠키를 하나씩 대조하지 않고, state로 찾은 시도의 쿠키만 선택해 저장된 해시와 비교한다.
        val browserBinding = browserBindings[stored.id] ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        val submittedDigest = secrets.digestBrowserBinding(browserBinding)
        if (!secrets.matchesDigest(submittedDigest, stored.browserBindingDigest)) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        val encryptedVerifier =
            stored.encryptedPkceVerifier
                ?: throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        // 처리 중 상태로 바꾸면서 PKCE 암호문을 DB에서 지우고, 이번 콜백의 후속 처리에만 넘긴다.
        if (!port.markClaimed(stored.id, now)) {
            throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        }
        return ClaimedOAuthAuthorization(stored.id, stored.nonceDigest, encryptedVerifier, stored.returnTo, stored.returnOrigin)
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
    val returnOrigin: String,
) {
    /** nonce digest와 PKCE 암호문이 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String = "ClaimedOAuthAuthorization(transactionId=$transactionId, returnTo=$returnTo, secrets=[REDACTED])"
}
