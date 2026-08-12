package kr.co.mate.mate_api.application.port.out.auth.command

import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import java.time.OffsetDateTime
import java.util.UUID

/** 신규 이메일 인증 요청과 인증번호 검증값을 DB에 저장할 때 전달하는 값이다. */
data class EmailVerificationChallengeInsertCommand(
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
)

/** 잠근 이메일 인증 요청의 상태와 발송·만료·완료 시각을 DB에 반영할 때 전달하는 값이다. */
data class EmailVerificationChallengeUpdateCommand(
    val id: UUID,
    val codeDigest: String?,
    val status: EmailVerificationChallengeStatus,
    val failedAttemptCount: Int,
    val sentAt: OffsetDateTime?,
    val expiresAt: OffsetDateTime?,
    val completedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
)
