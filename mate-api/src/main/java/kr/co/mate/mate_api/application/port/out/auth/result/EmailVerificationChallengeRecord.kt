package kr.co.mate.mate_api.application.port.out.auth.result

import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** DB에서 조회한 이메일 인증 요청의 현재 상태, 실패 횟수와 발송·만료·완료 시각이다. */
data class EmailVerificationChallengeRecord(
    val id: UUID,
    val email: Email,
    val codeDigest: String?,
    val status: EmailVerificationChallengeStatus,
    val failedAttemptCount: Int,
    val requestedAt: OffsetDateTime,
    val sentAt: OffsetDateTime?,
    val expiresAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
