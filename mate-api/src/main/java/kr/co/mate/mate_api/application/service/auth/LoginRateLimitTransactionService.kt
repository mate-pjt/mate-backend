package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.domain.common.vo.Email
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 로그인 BCrypt 전 제한 확인과 실패 후 횟수 기록을 각각 독립된 짧은 transaction으로 처리한다. */
@Service
class LoginRateLimitTransactionService(
    private val rateLimits: AuthRateLimitService,
    private val clock: Clock,
) {
    /** BCrypt를 수행하기 전에 실패 제한을 확인하고 이메일+IP·IP 시도 횟수를 원자적으로 선점한다. */
    @Transactional
    fun checkAllowed(
        email: Email,
        clientIp: String,
    ): LoginRateLimitOutcome {
        val now = OffsetDateTime.now(clock)
        return when (val limit = rateLimits.reserveLoginAttempt(email, clientIp, now)) {
            LoginAttemptLimit.Allowed -> LoginRateLimitOutcome.Allowed
            is LoginAttemptLimit.Blocked -> LoginRateLimitOutcome.Blocked(limit.retryAfterSeconds)
        }
    }

    /** BCrypt 또는 credential snapshot 검증 실패를 재판정하고 허용된 경우에만 두 횟수를 함께 증가시킨다. */
    @Transactional
    fun recordFailure(
        email: Email,
        clientIp: String,
    ): LoginFailureRecordOutcome {
        val now = OffsetDateTime.now(clock)
        return when (val limit = rateLimits.lockLoginFailures(email, clientIp, now)) {
            is LoginFailureLimit.Allowed -> {
                rateLimits.recordLoginFailure(limit, now)
                LoginFailureRecordOutcome.Recorded
            }

            is LoginFailureLimit.Blocked -> LoginFailureRecordOutcome.Blocked(limit.retryAfterSeconds)
        }
    }
}

/** BCrypt 실행 전 로그인을 시도할 수 있는지 나타낸다. */
sealed interface LoginRateLimitOutcome {
    data object Allowed : LoginRateLimitOutcome

    data class Blocked(
        val retryAfterSeconds: Long,
    ) : LoginRateLimitOutcome
}

/** 실패 횟수가 commit됐는지 또는 이미 제한돼 증가하지 않았는지 나타낸다. */
sealed interface LoginFailureRecordOutcome {
    data object Recorded : LoginFailureRecordOutcome

    data class Blocked(
        val retryAfterSeconds: Long,
    ) : LoginFailureRecordOutcome
}
