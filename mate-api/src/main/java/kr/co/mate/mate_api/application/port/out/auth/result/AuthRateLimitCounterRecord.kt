package kr.co.mate.mate_api.application.port.out.auth.result

import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import java.time.OffsetDateTime

/** DB에서 조회한 인증 제한 counter의 현재 window 값이다. */
data class AuthRateLimitCounterRecord(
    val scope: AuthRateLimitScope,
    val subjectDigest: String,
    val windowStartedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    val attemptCount: Int,
    val nextAllowedAt: OffsetDateTime?,
    val updatedAt: OffsetDateTime,
)
