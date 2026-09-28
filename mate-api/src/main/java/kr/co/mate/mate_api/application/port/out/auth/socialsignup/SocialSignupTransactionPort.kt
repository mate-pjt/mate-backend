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

    /**
     * Google 검증 성공 시 같은 로그인 시도 ID·쿠키 검증값·시작 프론트와 프로필을 보관한다.
     * @param command 서버가 검증한 Google 사용자와 로그인 시도에서 가져온 가입 후보
     * @return 새 PENDING 후보. 같은 ID·검증값 또는 같은 Google 계정의 PENDING 후보가 이미 있으면 null
     */
    fun insertIfAbsent(command: SocialSignupTransactionInsertCommand): SocialSignupTransactionRecord?

    /**
     * 로그인 시도 ID로 가입 화면에 필요한 저장 정보를 조회한다. 쿠키·Origin 검증은 호출자가 수행한다.
     * @param flowId 가입 후보와 동일한 로그인 시도의 ID
     * @return 저장된 가입 후보. 아직 Google 인증으로 후보를 만들지 않았으면 null
     */
    fun findById(flowId: UUID): SocialSignupTransactionRecord?

    /**
     * 가입 완료와 같은 Google 계정의 새 콜백을 직렬화하도록 가입 행을 잠근다.
     * @param flowId 완료할 가입 후보와 동일한 로그인 시도의 ID
     * @return 잠근 가입 후보. 저장된 후보가 없으면 null
     */
    fun findByIdForUpdate(flowId: UUID): SocialSignupTransactionRecord?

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
    /** Google 인증을 시작한 flowId와 같은 값이다. */
    val id: UUID,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    /** 별도 가입 토큰이 아닌 로그인 시작 쿠키의 검증값이다. 소비·교체되면 제거한다. */
    val tokenDigest: String,
    val verifiedEmail: Email,
    val suggestedName: String?,
    val profileImageUrl: String?,
    val returnTo: String,
    val returnOrigin: String,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
) {
    /** provider profile과 ticket digest가 문자열 출력에 노출되지 않게 한다. */
    override fun toString(): String =
        "SocialSignupTransactionInsertCommand(id=$id, provider=$provider, returnTo=$returnTo, profile=[REDACTED], ticket=[REDACTED])"
}

/** 저장된 소셜 가입 거래의 profile snapshot과 lifecycle이다. */
class SocialSignupTransactionRecord(
    /** Google 인증을 시작한 flowId와 같은 값이다. */
    val id: UUID,
    val provider: SocialAuthProvider,
    val subject: SocialSubject,
    /** 별도 가입 토큰이 아닌 로그인 시작 쿠키의 검증값이다. 소비·교체되면 제거한다. */
    val tokenDigest: String?,
    val verifiedEmail: Email,
    val suggestedName: String?,
    val profileImageUrl: String?,
    val returnTo: String,
    val returnOrigin: String,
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
