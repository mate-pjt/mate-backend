package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/** 인증 abuse 제한 window의 현재 시도 횟수와 다음 허용 시각을 표현한다. */
class AuthRateLimitCounter(
    val scope: AuthRateLimitScope,
    subjectDigest: String,
    windowStartedAt: OffsetDateTime,
    expiresAt: OffsetDateTime,
    attemptCount: Int,
    nextAllowedAt: OffsetDateTime? = null,
) {
    val subjectDigest: String = subjectDigest.requireDigest()
    var windowStartedAt: OffsetDateTime = windowStartedAt
        private set
    var expiresAt: OffsetDateTime = expiresAt
        private set
    var attemptCount: Int = attemptCount
        private set
    var nextAllowedAt: OffsetDateTime? = nextAllowedAt
        private set

    init {
        if (!expiresAt.isAfter(windowStartedAt) || attemptCount < 0 || nextAllowedAt?.isBefore(windowStartedAt) == true) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "인증 제한 window 값이 올바르지 않습니다.")
        }
    }

    /** 현재 window의 시도 횟수를 하나 증가시키고 선택적으로 cooldown을 갱신한다. */
    fun increment(nextAllowedAt: OffsetDateTime? = this.nextAllowedAt): Int {
        if (nextAllowedAt?.isBefore(windowStartedAt) == true) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "다음 허용 시각이 window 시작보다 빠릅니다.")
        }
        attemptCount += 1
        this.nextAllowedAt = nextAllowedAt
        return attemptCount
    }

    /** 만료된 제한 window를 새 구간의 0회 상태로 초기화한다. */
    fun resetWindow(
        windowStartedAt: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ) {
        if (!expiresAt.isAfter(windowStartedAt)) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "인증 제한 window 값이 올바르지 않습니다.")
        }
        this.windowStartedAt = windowStartedAt
        this.expiresAt = expiresAt
        attemptCount = 0
        nextAllowedAt = null
    }

    /** 이메일이나 IP 원문 대신 저장되는 HMAC 값이 비어 있지 않은지 검증한다. */
    private fun String.requireDigest(): String {
        if (isBlank()) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "인증 제한 subject digest는 필수입니다.")
        }
        return this
    }
}
