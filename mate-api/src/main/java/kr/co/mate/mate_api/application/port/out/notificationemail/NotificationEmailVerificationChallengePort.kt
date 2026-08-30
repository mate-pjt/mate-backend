package kr.co.mate.mate_api.application.port.out.notificationemail

import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** 계정별 최신 대체 이메일 인증 요청 한 건을 저장하고 잠금 조회한다. */
interface NotificationEmailVerificationChallengePort {
    /** 인증번호 확인을 위해 요청 ID가 가리키는 최신 challenge를 잠가 읽는다. */
    fun findByIdForUpdate(verificationId: UUID): NotificationEmailVerificationChallengeRecord?

    /** 시작과 재전송의 공통 cooldown을 판단하기 위해 계정의 최신 challenge를 잠가 읽는다. */
    fun findByAccountIdForUpdate(accountId: Long): NotificationEmailVerificationChallengeRecord?

    /** 이전 요청을 제거하고 새 인증번호 요청을 계정의 유일한 최신 challenge로 저장한다. */
    fun replace(command: ReplaceNotificationEmailVerificationChallengeCommand): NotificationEmailVerificationChallengeRecord

    /** 동시에 바뀐 요청을 덮지 않도록 예상 실패 횟수가 같을 때만 다음 횟수를 저장한다. */
    fun updateFailedAttemptCount(
        verificationId: UUID,
        expectedFailedAttemptCount: Int,
        nextFailedAttemptCount: Int,
        updatedAt: OffsetDateTime,
    ): Boolean

    /** 메일 실패·만료·인증 완료 시 동일 계정의 해당 요청만 삭제한다. */
    fun deleteById(
        verificationId: UUID,
        accountId: Long,
    ): Boolean
}

/** DB의 최신 이메일 인증 요청을 application 계층에 전달하며 비밀값 출력은 차단한다. */
data class NotificationEmailVerificationChallengeRecord(
    val id: UUID,
    val accountId: Long,
    val targetEmail: Email,
    val codeDigest: String,
    val failedAttemptCount: Int,
    val requestedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    /** 개인정보와 인증번호 검증값이 기본 문자열 출력에 포함되지 않게 한다. */
    override fun toString(): String =
        "NotificationEmailVerificationChallengeRecord(" +
            "id=$id, accountId=$accountId, targetEmail=[REDACTED], codeDigest=[REDACTED], " +
            "failedAttemptCount=$failedAttemptCount, requestedAt=$requestedAt, expiresAt=$expiresAt, updatedAt=$updatedAt)"
}

/** 기존 요청을 대체할 새 이메일 인증 요청이며 원문 코드는 포함하지 않는다. */
data class ReplaceNotificationEmailVerificationChallengeCommand(
    val id: UUID,
    val accountId: Long,
    val targetEmail: Email,
    val codeDigest: String,
    val requestedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
) {
    /** 메일로만 전달할 인증번호와 연결되는 이메일·digest가 로그에 노출되지 않게 한다. */
    override fun toString(): String =
        "ReplaceNotificationEmailVerificationChallengeCommand(" +
            "id=$id, accountId=$accountId, targetEmail=[REDACTED], codeDigest=[REDACTED], " +
            "requestedAt=$requestedAt, expiresAt=$expiresAt)"
}
