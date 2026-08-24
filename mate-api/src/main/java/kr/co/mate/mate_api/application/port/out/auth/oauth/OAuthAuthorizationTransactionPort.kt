package kr.co.mate.mate_api.application.port.out.auth.oauth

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

    /** 외부 검증 뒤 terminal 상태 확정 transaction에서 OAuth 요청을 잠금 조회한다. */
    fun findByIdForUpdate(transactionId: UUID): OAuthAuthorizationRecord?

    /** 잠근 PENDING 요청을 CLAIMED로 바꾸면서 암호화 verifier를 즉시 제거한다. */
    fun markClaimed(
        transactionId: UUID,
        claimedAt: OffsetDateTime,
    ): Boolean

    /** 잠근 CLAIMED 요청을 성공 완료한다. */
    fun markCompleted(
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
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
) {
    /** 저장용 검증값과 암호문을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "OAuthAuthorizationInsertCommand(id=$id, provider=$provider, returnTo=$returnTo, secrets=[REDACTED])"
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
    val status: OAuthAuthorizationStatus,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val claimedAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val failedAt: OffsetDateTime?,
) {
    /** 검증값과 PKCE 암호문이 record logging에 포함되지 않게 한다. */
    override fun toString(): String =
        "OAuthAuthorizationRecord(id=$id, provider=$provider, status=$status, returnTo=$returnTo, secrets=[REDACTED])"
}
