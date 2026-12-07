package kr.co.mate.mate_api.domain.adminaccount

import java.time.Duration
import java.time.OffsetDateTime

/** 관리자 비밀번호의 종류. TEMPORARY는 최고 관리자가 발급해 첫 로그인 때 바꿔야 하고, PERMANENT는 관리자가 직접 정한 비밀번호다. */
enum class AdminPasswordKind { TEMPORARY, PERMANENT }

/** 관리자 비밀번호 규칙 중 서버가 정하는 값이다. */
object AdminCredentialRules {
    /** 임시 비밀번호를 쓸 수 있는 기간. 전달 과정에서 새도 오래 쓰지 못하게 짧게 둔다. */
    val TEMPORARY_PASSWORD_VALIDITY: Duration = Duration.ofHours(24)
}

/**
 * 관리자 한 명의 비밀번호와 실패 잠금 상태다.
 *
 * @property temporaryExpiresAt TEMPORARY일 때만 값이 있다
 * @property failedAttemptCount 연속으로 틀린 횟수
 * @property lockedUntil 이 시각까지 로그인을 막는다. 지난 시각이면 잠금이 끝난 것이다
 */
class AdminCredential(
    val adminAccountId: Long,
    val passwordHash: String,
    val kind: AdminPasswordKind,
    val temporaryExpiresAt: OffsetDateTime?,
    val failedAttemptCount: Int,
    val lockedUntil: OffsetDateTime?,
) {
    /** 지금 잠겨 있는지. 시각 비교는 시간대 오프셋과 관계없이 같은 순간을 같게 보도록 isBefore로 한다. */
    fun isLocked(now: OffsetDateTime): Boolean = lockedUntil != null && now.isBefore(lockedUntil)

    /** 임시 비밀번호이고 만료 시각이 지났는지. 만료 시각과 같으면 이미 끝난 것으로 본다. */
    fun isTemporaryExpired(now: OffsetDateTime): Boolean =
        kind == AdminPasswordKind.TEMPORARY && temporaryExpiresAt != null && !now.isBefore(temporaryExpiresAt)

    /** 실패 기록을 지울 것이 있는지. */
    val hasFailures: Boolean
        get() = failedAttemptCount > 0 || lockedUntil != null

    /**
     * 비밀번호를 한 번 더 틀렸을 때의 실패 횟수와 잠금 시각을 정한다. 잠금이 이미 끝났으면 0부터 다시 센다.
     * @param maxFailedAttempts 이 횟수에 닿으면 잠근다
     * @param lockDuration 잠그는 시간
     * @return 새 실패 횟수와 잠금 시각(잠그지 않으면 null)
     */
    fun afterFailure(
        now: OffsetDateTime,
        maxFailedAttempts: Int,
        lockDuration: Duration,
    ): AdminFailureState {
        val previous = if (lockedUntil != null && !now.isBefore(lockedUntil)) 0 else failedAttemptCount
        val count = previous + 1
        return AdminFailureState(count, if (count >= maxFailedAttempts) now.plus(lockDuration) else null)
    }

    /** 해시가 로그에 남지 않게 한다. */
    override fun toString(): String =
        "AdminCredential(adminAccountId=$adminAccountId, kind=$kind, failedAttemptCount=$failedAttemptCount, " +
            "lockedUntil=$lockedUntil, passwordHash=[REDACTED])"
}

/** 실패를 하나 더한 뒤의 실패 횟수와 잠금 시각이다. */
data class AdminFailureState(
    val failedAttemptCount: Int,
    val lockedUntil: OffsetDateTime?,
)
