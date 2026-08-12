package kr.co.mate.mate_api.application.service.auth

import kr.co.mate.mate_api.application.port.out.auth.AuthRateLimitPort
import kr.co.mate.mate_api.application.port.out.auth.AuthenticationSecretPort
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthRateLimitCounterRecord
import kr.co.mate.mate_api.domain.auth.entity.AuthRateLimitCounter
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.AuthenticationProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.net.InetAddress
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.math.max

/** 이메일·IP별 요청 횟수를 잠가 확인하고, 모든 제한을 통과한 요청의 횟수만 한꺼번에 증가시킨다. */
@Service
class AuthRateLimitService(
    private val port: AuthRateLimitPort,
    private val secrets: AuthenticationSecretPort,
    private val properties: AuthenticationProperties,
) {
    /**
     * 이메일과 IP에 적용되는 다섯 가지 발송 제한을 항상 같은 순서로 잠근다.
     * 하나라도 초과했다면 어떤 횟수도 증가시키지 않고, 모두 허용될 때만 다섯 횟수를 함께 증가시킨다.
     */
    fun reserveEmailSend(
        email: Email,
        clientIp: String,
        now: OffsetDateTime,
    ): RateLimitDecision {
        val normalizedIp = normalizeIp(clientIp)
        val specs =
            listOf(
                spec(AuthRateLimitScope.EMAIL_SEND_COOLDOWN, email.value, properties.resendAfter, Int.MAX_VALUE, true),
                spec(AuthRateLimitScope.EMAIL_SEND_HOURLY, email.value, Duration.ofHours(1), properties.rateLimits.emailSendHourlyLimit),
                spec(AuthRateLimitScope.EMAIL_SEND_DAILY, email.value, Duration.ofDays(1), properties.rateLimits.emailSendDailyLimit),
                spec(AuthRateLimitScope.IP_SEND_HOURLY, normalizedIp, Duration.ofHours(1), properties.rateLimits.ipSendHourlyLimit),
                spec(AuthRateLimitScope.IP_SEND_DAILY, normalizedIp, Duration.ofDays(1), properties.rateLimits.ipSendDailyLimit),
            ).sortedWith(compareBy<RateLimitSpec> { it.scope.name }.thenBy { it.subjectDigest })
        val counters = specs.map { lock(it, now) }
        counters.filter { it.reset }.forEach { persist(it, now) }

        val retryAfter = counters.mapNotNull { it.retryAfterSeconds(now) }.maxOrNull()
        if (retryAfter != null) return RateLimitDecision.Blocked(retryAfter)

        counters.forEach {
            it.counter.increment(if (it.spec.cooldown) now.plus(properties.resendAfter) else it.counter.nextAllowedAt)
            persist(it, now)
        }
        return RateLimitDecision.Allowed
    }

    /** IP별 인증번호 실패 횟수를 잠가 현재 요청의 인증번호를 확인해도 되는지 판단한다. */
    fun lockVerificationFailure(
        clientIp: String,
        now: OffsetDateTime,
    ): VerificationFailureLimit {
        val spec =
            spec(
                AuthRateLimitScope.IP_VERIFICATION_FAILURE,
                normalizeIp(clientIp),
                properties.rateLimits.ipVerificationFailureWindow,
                properties.rateLimits.ipVerificationFailureLimit,
            )
        val locked = lock(spec, now)
        if (locked.reset) persist(locked, now)
        val retry = locked.retryAfterSeconds(now)
        return if (retry == null) VerificationFailureLimit.Allowed(locked) else VerificationFailureLimit.Blocked(retry)
    }

    /** 인증번호가 잘못된 것으로 결정된 같은 트랜잭션에서 해당 IP의 실패 횟수를 증가시킨다. */
    fun recordVerificationFailure(
        allowed: VerificationFailureLimit.Allowed,
        now: OffsetDateTime,
    ) {
        allowed.locked.counter.increment()
        persist(allowed.locked, now)
    }

    /** 실패·시도 counter를 함께 잠가 제한을 확인하고, 허용된 요청의 BCrypt 진입 횟수를 commit 전에 선점한다. */
    fun reserveLoginAttempt(
        email: Email,
        clientIp: String,
        now: OffsetDateTime,
    ): LoginAttemptLimit {
        val normalizedIp = normalizeIp(clientIp)
        val specs =
            (loginAttemptSpecs(email, normalizedIp) + loginFailureSpecs(email, normalizedIp))
                .sortedWith(compareBy<RateLimitSpec> { it.scope.name }.thenBy { it.subjectDigest })
        val counters = specs.map { lock(it, now) }
        counters.filter { it.reset }.forEach { persist(it, now) }
        val retryAfter = counters.mapNotNull { it.retryAfterSeconds(now) }.maxOrNull()
        if (retryAfter != null) return LoginAttemptLimit.Blocked(retryAfter)

        counters
            .filter { it.spec.scope.isLoginAttempt() }
            .forEach {
                it.counter.increment()
                persist(it, now)
            }
        return LoginAttemptLimit.Allowed
    }

    /** 이메일+IP와 IP 전체 로그인 실패 counter를 정렬 잠금하고 만료 window를 저장한 뒤 제한을 판정한다. */
    fun lockLoginFailures(
        email: Email,
        clientIp: String,
        now: OffsetDateTime,
    ): LoginFailureLimit {
        val normalizedIp = normalizeIp(clientIp)
        val specs = loginFailureSpecs(email, normalizedIp)
        val counters = specs.map { lock(it, now) }
        counters.filter { it.reset }.forEach { persist(it, now) }
        val retryAfter = counters.mapNotNull { it.retryAfterSeconds(now) }.maxOrNull()
        return if (retryAfter == null) LoginFailureLimit.Allowed(counters) else LoginFailureLimit.Blocked(retryAfter)
    }

    /** 실패 제한 재판정을 통과한 transaction에서 두 로그인 실패 횟수를 함께 증가시킨다. */
    fun recordLoginFailure(
        allowed: LoginFailureLimit.Allowed,
        now: OffsetDateTime,
    ) {
        allowed.locked.forEach {
            it.counter.increment()
            persist(it, now)
        }
    }

    /** 정상 로그인 transaction에서 해당 이메일+IP 실패 이력만 새 0회 window로 초기화한다. */
    fun resetEmailIpLoginFailures(
        email: Email,
        clientIp: String,
        now: OffsetDateTime,
    ) {
        val normalizedIp = normalizeIp(clientIp)
        val spec =
            spec(
                AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE,
                emailIpSubject(email, normalizedIp),
                properties.rateLimits.loginFailureWindow,
                properties.rateLimits.emailIpLoginFailureLimit,
            )
        val locked = lock(spec, now)
        locked.counter.resetWindow(now, now.plus(spec.window))
        persist(LockedCounter(spec, locked.counter, reset = true), now)
    }

    /** 두 로그인 제한의 subject를 동일하게 정규화하고 항상 scope·digest 순서로 잠그도록 구성한다. */
    private fun loginFailureSpecs(
        email: Email,
        normalizedIp: String,
    ): List<RateLimitSpec> =
        listOf(
            spec(
                AuthRateLimitScope.EMAIL_IP_LOGIN_FAILURE,
                emailIpSubject(email, normalizedIp),
                properties.rateLimits.loginFailureWindow,
                properties.rateLimits.emailIpLoginFailureLimit,
            ),
            spec(
                AuthRateLimitScope.IP_LOGIN_FAILURE,
                normalizedIp,
                properties.rateLimits.loginFailureWindow,
                properties.rateLimits.ipLoginFailureLimit,
            ),
        ).sortedWith(compareBy<RateLimitSpec> { it.scope.name }.thenBy { it.subjectDigest })

    /** BCrypt 진입 횟수도 실패 제한과 같은 익명 subject·window·한도를 사용하되 별도 scope로 집계한다. */
    private fun loginAttemptSpecs(
        email: Email,
        normalizedIp: String,
    ): List<RateLimitSpec> =
        listOf(
            spec(
                AuthRateLimitScope.EMAIL_IP_LOGIN_ATTEMPT,
                emailIpSubject(email, normalizedIp),
                properties.rateLimits.loginFailureWindow,
                properties.rateLimits.emailIpLoginFailureLimit,
            ),
            spec(
                AuthRateLimitScope.IP_LOGIN_ATTEMPT,
                normalizedIp,
                properties.rateLimits.loginFailureWindow,
                properties.rateLimits.ipLoginFailureLimit,
            ),
        )

    /** 실패 scope와 분리된 두 scope만 BCrypt 진입 선점 시 증가시킨다. */
    private fun AuthRateLimitScope.isLoginAttempt(): Boolean =
        this == AuthRateLimitScope.EMAIL_IP_LOGIN_ATTEMPT || this == AuthRateLimitScope.IP_LOGIN_ATTEMPT

    /** 이메일과 IP 경계가 모호해지지 않도록 NUL 구분자를 포함한 로그인 제한 subject를 만든다. */
    private fun emailIpSubject(
        email: Email,
        normalizedIp: String,
    ): String = "${email.value}\u0000$normalizedIp"

    /** 이메일이나 IP 원문을 저장하지 않도록 제한 종류와 정규화된 값을 HMAC으로 변환한다. */
    private fun spec(
        scope: AuthRateLimitScope,
        subject: String,
        window: Duration,
        limit: Int,
        cooldown: Boolean = false,
    ) = RateLimitSpec(scope, secrets.digestRateLimitSubject(scope, subject), window, limit, cooldown)

    /** 최초 요청이면 횟수 행을 중복 없이 생성하고 잠근 뒤, 집계 기간이 끝났다면 0회로 초기화한다. */
    private fun lock(
        spec: RateLimitSpec,
        now: OffsetDateTime,
    ): LockedCounter {
        val record =
            port.findOrCreateForUpdate(
                AuthRateLimitCounterInsertCommand(spec.scope, spec.subjectDigest, now, now.plus(spec.window), 0, null, now),
            )
        val counter = record.toDomain()
        val reset = !now.isBefore(counter.expiresAt)
        if (reset) counter.resetWindow(now, now.plus(spec.window))
        return LockedCounter(spec, counter, reset)
    }

    /** 잠근 요청 횟수를 저장하고 대상 행이 사라졌다면 DB 처리 오류로 간주한다. */
    private fun persist(
        locked: LockedCounter,
        now: OffsetDateTime,
    ) {
        val updated =
            port.update(
                AuthRateLimitCounterUpdateCommand(
                    locked.counter.scope,
                    locked.counter.subjectDigest,
                    locked.counter.windowStartedAt,
                    locked.counter.expiresAt,
                    locked.counter.attemptCount,
                    locked.counter.nextAllowedAt,
                    now,
                ),
            )
        if (!updated) throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    /** 재발송 대기시간과 기간별 횟수 제한 중 더 기다려야 하는 시간을 초 단위로 올림 계산한다. */
    private fun LockedCounter.retryAfterSeconds(now: OffsetDateTime): Long? {
        val blockedUntil =
            when {
                spec.cooldown && counter.nextAllowedAt?.isAfter(now) == true -> counter.nextAllowedAt
                counter.attemptCount >= spec.limit -> counter.expiresAt
                else -> null
            } ?: return null
        return max(1L, (Duration.between(now, blockedUntil).toMillis() + 999L) / 1000L)
    }

    /** 같은 IP의 여러 문자열 표기를 하나의 주소로 통일해 요청 제한 우회를 막는다. */
    private fun normalizeIp(raw: String): String =
        runCatching { InetAddress.getByName(raw.trim()).hostAddress }
            .getOrElse { throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "클라이언트 IP가 올바르지 않습니다.") }

    /** DB에서 읽은 요청 횟수를 집계 기간 초기화와 증가 규칙을 가진 도메인 객체로 복원한다. */
    private fun AuthRateLimitCounterRecord.toDomain() =
        AuthRateLimitCounter(scope, subjectDigest, windowStartedAt, expiresAt, attemptCount, nextAllowedAt)
}

/** 발송 횟수가 증가됐는지, 제한됐다면 몇 초 뒤 다시 요청할 수 있는지를 나타낸다. */
sealed interface RateLimitDecision {
    data object Allowed : RateLimitDecision

    data class Blocked(
        val retryAfterSeconds: Long,
    ) : RateLimitDecision
}

/** 인증번호 확인을 허용할지와, 실패 시 같은 트랜잭션에서 증가시킬 IP별 횟수를 전달한다. */
sealed interface VerificationFailureLimit {
    class Allowed internal constructor(
        internal val locked: LockedCounter,
    ) : VerificationFailureLimit

    data class Blocked(
        val retryAfterSeconds: Long,
    ) : VerificationFailureLimit
}

/** BCrypt 실행 횟수를 사전에 선점했는지 또는 기존 실패·시도 한도로 차단됐는지를 나타낸다. */
sealed interface LoginAttemptLimit {
    data object Allowed : LoginAttemptLimit

    data class Blocked(
        val retryAfterSeconds: Long,
    ) : LoginAttemptLimit
}

/** 로그인 실패 횟수를 증가시켜도 되는지와 현재 제한의 최대 재시도 시간을 전달한다. */
sealed interface LoginFailureLimit {
    class Allowed internal constructor(
        internal val locked: List<LockedCounter>,
    ) : LoginFailureLimit

    data class Blocked(
        val retryAfterSeconds: Long,
    ) : LoginFailureLimit
}

/** 하나의 요청 제한에 적용할 익명화된 대상, 집계 기간, 허용 횟수 정책이다. */
internal data class RateLimitSpec(
    val scope: AuthRateLimitScope,
    val subjectDigest: String,
    val window: Duration,
    val limit: Int,
    val cooldown: Boolean,
)

/** DB 행을 잠근 동안 사용할 요청 횟수와 집계 기간 초기화 여부다. */
internal class LockedCounter(
    val spec: RateLimitSpec,
    val counter: AuthRateLimitCounter,
    val reset: Boolean,
)
