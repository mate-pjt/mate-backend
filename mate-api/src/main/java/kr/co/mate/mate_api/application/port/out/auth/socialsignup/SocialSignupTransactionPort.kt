package kr.co.mate.mate_api.application.port.out.auth.socialsignup

import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupFailureReason
import kr.co.mate.mate_api.domain.auth.enums.SocialSignupStatus
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** Google callback profile을 Account 생성 전 일회용 가입 ticket으로 보존하는 저장 경계다. */
interface SocialSignupTransactionPort {
    /** 같은 subject의 현재 PENDING 거래를 교체하기 위해 잠금 조회한다. */
    fun findPendingByProviderAndSubjectForUpdate(
        provider: SocialAuthProvider,
        subject: SocialSubject,
    ): SocialSignupTransactionRecord?

    /** digest와 검증된 Google profile을 가진 새 PENDING 거래를 저장한다. */
    fun insertIfAbsent(command: SocialSignupTransactionInsertCommand): SocialSignupTransactionRecord?

    /** current 화면의 cookie digest로 가입 거래를 조회한다. */
    fun findByTokenDigest(tokenDigest: String): SocialSignupTransactionRecord?

    /** 가입 완료 transaction에서 cookie digest와 일치하는 거래를 잠금 조회한다. */
    fun findByTokenDigestForUpdate(tokenDigest: String): SocialSignupTransactionRecord?

    /** 이전 PENDING 거래를 token 재사용이 불가능한 REPLACED 상태로 바꾼다. */
    fun markReplaced(
        transactionId: UUID,
        reason: SocialSignupFailureReason,
        replacedAt: OffsetDateTime,
    ): Boolean

    /** 완료한 PENDING 거래를 CONSUMED로 전이하면서 token digest를 제거한다. */
    fun markConsumed(
        transactionId: UUID,
        consumedAt: OffsetDateTime,
    ): Boolean
}

/** callback 확정 transaction에서 저장할 검증된 신규 가입 snapshot이다. */
class SocialSignupTransactionInsertCommand(
    val id: UUID,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    val tokenDigest: String,
    val verifiedEmail: Email,
    val suggestedName: String?,
    val profileImageUrl: String?,
    val returnTo: String,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
) {
    /** provider profile과 ticket digest가 문자열 출력에 노출되지 않게 한다. */
    override fun toString(): String =
        "SocialSignupTransactionInsertCommand(id=$id, provider=$provider, returnTo=$returnTo, profile=[REDACTED], ticket=[REDACTED])"
}

/** 저장된 소셜 가입 거래의 profile snapshot과 lifecycle이다. */
class SocialSignupTransactionRecord(
    val id: UUID,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    val tokenDigest: String?,
    val verifiedEmail: Email,
    val suggestedName: String?,
    val profileImageUrl: String?,
    val returnTo: String,
    val status: SocialSignupStatus,
    val failureReason: SocialSignupFailureReason?,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val consumedAt: OffsetDateTime?,
    val failedAt: OffsetDateTime?,
) {
    /** identity/profile/ticket snapshot이 record logging에 포함되지 않게 한다. */
    override fun toString(): String =
        "SocialSignupTransactionRecord(id=$id, provider=$provider, status=$status, profile=[REDACTED], ticket=[REDACTED])"
}
