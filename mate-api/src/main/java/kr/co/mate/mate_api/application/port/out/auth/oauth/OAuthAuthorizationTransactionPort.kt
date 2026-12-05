package kr.co.mate.mate_api.application.port.out.auth.oauth

import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationPurpose
import kr.co.mate.mate_api.domain.auth.enums.OAuthAuthorizationStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import java.time.OffsetDateTime
import java.util.UUID

/** OAuth 요청을 한 번만 claim하고 terminal 상태로 끝내기 위한 저장 경계다. */
interface OAuthAuthorizationTransactionPort {
    /** PENDING OAuth 요청을 저장한다. */
    fun insert(command: OAuthAuthorizationInsertCommand): OAuthAuthorizationRecord

    /** callback claim transaction에서 state 검증값으로 OAuth 요청을 잠금 조회한다. */
    fun findByStateDigestForUpdate(stateDigest: String): OAuthAuthorizationRecord?

    /**
     * Google 인증 결과 저장 또는 세션 완료 트랜잭션 동안 로그인 시도를 잠금 조회한다.
     * @param transactionId 콜백 또는 완료 요청이 처리할 로그인 시도 ID
     * @return 잠근 시도 기록. 저장 기록이 없으면 null
     */
    fun findByIdForUpdate(transactionId: UUID): OAuthAuthorizationRecord?

    /** 잠근 PENDING 요청을 CLAIMED로 바꾸면서 암호화 verifier를 즉시 제거한다. */
    fun markClaimed(
        transactionId: UUID,
        claimedAt: OffsetDateTime,
    ): Boolean

    /**
     * 잠근 CLAIMED 요청을 신규 가입 결과로 완료한다. 기존 회원 세션 발급 권한은 만들지 않는다.
     * @param transactionId Google 인증 처리 중인 로그인 시도 ID
     * @param completedAt 신규 가입 후보 저장이 끝난 시각
     * @return CLAIMED인 한 시도를 완료했으면 true, 이미 다른 상태이면 false
     */
    fun markCompleted(
        transactionId: UUID,
        completedAt: OffsetDateTime,
    ): Boolean

    /**
     * Google 인증으로 확인한 기존 회원을 기록하고 브라우저의 완료 요청을 기다린다.
     * @param command 인증된 회원과 완료 요청의 절대 만료를 포함한 결과
     * @return CLAIMED 시도에 결과를 한 번 저장했으면 true, 다른 상태이면 false
     */
    fun markAuthenticated(command: OAuthAuthenticatedAccountCommand): Boolean

    /**
     * 같은 트랜잭션의 세션 발급과 함께 기존 회원의 완료 권한을 한 번 소비한다.
     * @param transactionId 세션 발급을 요청한 로그인 시도 ID
     * @param completedAt 세션을 발급하는 기준 시각. 완료 만료 시각 미만이어야 한다.
     * @return 인증된 기존 회원의 유효한 미소비 시도였으면 true, 아니면 false
     */
    fun consumeSessionCompletion(
        transactionId: UUID,
        completedAt: OffsetDateTime,
    ): Boolean

    /** 외부 검증 또는 후속 확정에 실패한 CLAIMED 요청을 재사용 불가 상태로 만든다. */
    fun markFailed(
        transactionId: UUID,
        failedAt: OffsetDateTime,
    ): Boolean
}

/** 새 OAuth 요청을 DB에 저장할 때 전달하는 값이다. */
class OAuthAuthorizationInsertCommand(
    val id: UUID,
    val provider: SocialAuthProvider,
    val stateDigest: String,
    val browserBindingDigest: String,
    val nonceDigest: String,
    val encryptedPkceVerifier: String,
    val returnTo: String,
    val returnOrigin: String,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    /** 사용자 로그인인지 관리자 로그인인지. 콜백은 같은 목적의 시도만 처리한다. */
    val purpose: OAuthAuthorizationPurpose = OAuthAuthorizationPurpose.USER_LOGIN,
) {
    /** 저장용 검증값과 암호문을 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "OAuthAuthorizationInsertCommand(id=$id, provider=$provider, purpose=$purpose, returnTo=$returnTo, secrets=[REDACTED])"
}

/** 저장된 OAuth 요청의 상태와 callback 확정에 필요한 최소값이다. */
class OAuthAuthorizationRecord(
    val id: UUID,
    val provider: SocialAuthProvider,
    val stateDigest: String,
    val browserBindingDigest: String,
    val nonceDigest: String,
    val encryptedPkceVerifier: String?,
    val returnTo: String,
    val returnOrigin: String,
    val status: OAuthAuthorizationStatus,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val claimedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val failedAt: OffsetDateTime?,
    /** 기존 회원으로 Google 인증을 마쳤을 때만 존재하는 회원 ID다. */
    val authenticatedAccountId: Long? = null,
    /** 기존 회원 완료 대기의 만료 시각. 해당 시각부터 완료 요청을 거절한다. */
    val sessionCompletionExpiresAt: OffsetDateTime? = null,
    /** 세션 발급까지 소비한 시각. null이면 아직 세션 완료 요청을 소비하지 않았다. */
    val sessionCompletedAt: OffsetDateTime? = null,
    /** 시도를 만든 로그인 종류. 이 값이 생기기 전에 만든 시도는 사용자 로그인이다. */
    val purpose: OAuthAuthorizationPurpose = OAuthAuthorizationPurpose.USER_LOGIN,
) {
    /** 검증값과 PKCE 암호문이 record logging에 포함되지 않게 한다. */
    override fun toString(): String =
        "OAuthAuthorizationRecord(id=$id, provider=$provider, status=$status, returnTo=$returnTo, secrets=[REDACTED])"
}

/** Google 인증 완료 시 저장할 회원과, 같은 브라우저가 세션 발급을 요청할 수 있는 기한이다. */
data class OAuthAuthenticatedAccountCommand(
    val transactionId: UUID,
    val accountId: Long,
    val authenticatedAt: OffsetDateTime,
    val completionExpiresAt: OffsetDateTime,
)
