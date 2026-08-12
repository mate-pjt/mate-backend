package kr.co.mate.mate_api.application.port.out.auth.command

import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import java.time.OffsetDateTime

/** 신규 인증 제한 counter를 저장할 때 전달하는 값이다. */
data class AuthRateLimitCounterInsertCommand(
    val scope: AuthRateLimitScope,
    val subjectDigest: String,
    val windowStartedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val attemptCount: Int,
    val nextAllowedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
)

/** 잠근 인증 제한 counter를 증가 또는 reset할 때 전달하는 값이다. */
data class AuthRateLimitCounterUpdateCommand(
    val scope: AuthRateLimitScope,
    val subjectDigest: String,
    val windowStartedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val attemptCount: Int,
    val nextAllowedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
)
