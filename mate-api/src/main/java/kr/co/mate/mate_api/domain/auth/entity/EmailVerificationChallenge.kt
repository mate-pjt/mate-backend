package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.EmailVerificationChallengeStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.Duration
import java.time.OffsetDateTime

/** 이메일 인증번호가 발송되기 전부터 확인·만료·폐기될 때까지의 상태와 실패 횟수를 관리한다. */
class EmailVerificationChallenge(
    val email: Email,
    codeDigest: String?,
    status: EmailVerificationChallengeStatus,
    failedAttemptCount: Int,
    val requestedAt: OffsetDateTime,
    sentAt: OffsetDateTime? = null,
    expiresAt: OffsetDateTime? = null,
    completedAt: OffsetDateTime? = null,
) {
    var codeDigest: String? = codeDigest
        private set
    var status: EmailVerificationChallengeStatus = status
        private set
    var failedAttemptCount: Int = failedAttemptCount
        private set
    var sentAt: OffsetDateTime? = sentAt
        private set
    var expiresAt: OffsetDateTime? = expiresAt
        private set
    var completedAt: OffsetDateTime? = completedAt
        private set

    init {
        requireValidLifecycle()
    }

    /** 메일 발송 성공 시 인증번호를 확인할 수 있는 상태로 바꾸고 만료 시각을 정한다. */
    fun markSent(
        sentAt: OffsetDateTime,
        validity: Duration,
    ) {
        requireState(EmailVerificationChallengeStatus.PENDING_SEND)
        if (sentAt.isBefore(requestedAt) || validity.isZero || validity.isNegative) {
            throw invalidInput("발송 시각과 인증번호 유효시간이 올바르지 않습니다.")
        }
        this.sentAt = sentAt
        expiresAt = sentAt.plus(validity)
        status = EmailVerificationChallengeStatus.SENT
    }

    /** 메일 발송 실패 시 인증번호 검증값을 제거해 더 이상 확인할 수 없게 한다. */
    fun markSendFailed(completedAt: OffsetDateTime) {
        requireState(EmailVerificationChallengeStatus.PENDING_SEND)
        complete(EmailVerificationChallengeStatus.SEND_FAILED, completedAt)
    }

    /** 더 최신 인증 요청이나 이미 발급된 가입 권한이 있으면 현재 인증 요청을 사용할 수 없게 만든다. */
    fun supersede(completedAt: OffsetDateTime) {
        if (status != EmailVerificationChallengeStatus.PENDING_SEND && status != EmailVerificationChallengeStatus.SENT) {
            throw stateConflict()
        }
        if (sentAt?.let(completedAt::isBefore) == true) {
            throw invalidInput("완료 시각은 발송 시각보다 빠를 수 없습니다.")
        }
        complete(EmailVerificationChallengeStatus.SUPERSEDED, completedAt)
    }

    /** 올바른 인증번호가 확인되면 재사용할 수 없는 확인 완료 상태로 바꾼다. */
    fun verify(completedAt: OffsetDateTime) {
        requireSentAndNotExpired(completedAt)
        complete(EmailVerificationChallengeStatus.VERIFIED, completedAt)
    }

    /** 잘못된 인증번호 시도를 기록하고 다섯 번째 실패에는 잠근다. */
    fun recordFailedAttempt(at: OffsetDateTime): Boolean {
        requireSentAndNotExpired(at)
        failedAttemptCount += 1
        if (failedAttemptCount >= MAX_FAILED_ATTEMPTS) {
            complete(EmailVerificationChallengeStatus.LOCKED, at)
            return true
        }
        return false
    }

    /** 유효시간이 지난 인증 요청에서 인증번호 검증값을 제거해 재사용을 막는다. */
    fun expire(at: OffsetDateTime) {
        requireState(EmailVerificationChallengeStatus.SENT)
        val currentExpiresAt = requireNotNull(expiresAt)
        if (at.isBefore(currentExpiresAt)) {
            throw stateConflict()
        }
        complete(EmailVerificationChallengeStatus.EXPIRED, at)
    }

    /** 메일 발송이 완료됐고 현재 시각이 인증번호 유효시간 안인지 함께 검증한다. */
    private fun requireSentAndNotExpired(at: OffsetDateTime) {
        requireState(EmailVerificationChallengeStatus.SENT)
        if (at.isBefore(requireNotNull(sentAt)) || !at.isBefore(requireNotNull(expiresAt))) {
            throw stateConflict()
        }
    }

    /** 확인·실패·폐기·만료로 처리가 끝날 때 인증번호 검증값을 제거해 재사용을 막는다. */
    private fun complete(
        next: EmailVerificationChallengeStatus,
        at: OffsetDateTime,
    ) {
        if (at.isBefore(requestedAt)) {
            throw invalidInput("완료 시각은 요청 시각보다 빠를 수 없습니다.")
        }
        codeDigest = null
        status = next
        completedAt = at
    }

    /** 현재 상태에서 허용되지 않은 상태 변경이나 이미 끝난 요청의 재처리를 거부한다. */
    private fun requireState(expected: EmailVerificationChallengeStatus) {
        if (status != expected) {
            throw stateConflict()
        }
    }

    /** 각 상태에 필요한 인증번호 검증값, 발송·만료·완료 시각과 실패 횟수의 조합을 검증한다. */
    private fun requireValidLifecycle() {
        if (failedAttemptCount !in 0..MAX_FAILED_ATTEMPTS) {
            throw invalidInput("인증번호 실패 횟수는 0회 이상 5회 이하여야 합니다.")
        }
        val currentCodeDigest = codeDigest
        val currentSentAt = sentAt
        val currentExpiresAt = expiresAt
        val currentCompletedAt = completedAt
        val digestPresent = !currentCodeDigest.isNullOrBlank()
        val validSentWindow =
            currentSentAt != null &&
                !currentSentAt.isBefore(requestedAt) &&
                currentExpiresAt != null &&
                currentExpiresAt.isAfter(currentSentAt)
        val completedAfterRequest = currentCompletedAt != null && !currentCompletedAt.isBefore(requestedAt)
        val completedInsideSentWindow =
            completedAfterRequest &&
                currentSentAt != null &&
                !currentCompletedAt!!.isBefore(currentSentAt) &&
                currentExpiresAt != null &&
                currentCompletedAt.isBefore(currentExpiresAt)
        val valid =
            when (status) {
                EmailVerificationChallengeStatus.PENDING_SEND ->
                    digestPresent &&
                        failedAttemptCount == 0 &&
                        currentSentAt == null &&
                        currentExpiresAt == null &&
                        currentCompletedAt == null
                EmailVerificationChallengeStatus.SENT ->
                    digestPresent &&
                        failedAttemptCount < MAX_FAILED_ATTEMPTS &&
                        validSentWindow &&
                        currentCompletedAt == null
                EmailVerificationChallengeStatus.VERIFIED ->
                    !digestPresent && failedAttemptCount < MAX_FAILED_ATTEMPTS && validSentWindow && completedInsideSentWindow
                EmailVerificationChallengeStatus.SEND_FAILED ->
                    !digestPresent &&
                        failedAttemptCount == 0 &&
                        currentSentAt == null &&
                        currentExpiresAt == null &&
                        completedAfterRequest
                EmailVerificationChallengeStatus.SUPERSEDED ->
                    !digestPresent &&
                        failedAttemptCount < MAX_FAILED_ATTEMPTS &&
                        completedAfterRequest &&
                        (
                            (currentSentAt == null && currentExpiresAt == null) ||
                                (validSentWindow && !currentCompletedAt!!.isBefore(currentSentAt!!))
                        )
                EmailVerificationChallengeStatus.EXPIRED ->
                    !digestPresent &&
                        failedAttemptCount < MAX_FAILED_ATTEMPTS &&
                        validSentWindow &&
                        currentCompletedAt != null &&
                        !currentCompletedAt.isBefore(currentExpiresAt!!)
                EmailVerificationChallengeStatus.LOCKED ->
                    !digestPresent &&
                        failedAttemptCount == MAX_FAILED_ATTEMPTS &&
                        validSentWindow &&
                        completedInsideSentWindow
            }
        if (!valid) {
            throw stateConflict()
        }
    }

    companion object {
        const val MAX_FAILED_ATTEMPTS = 5

        /** 호출자 입력값의 형식·시간 범위 위반을 공통 입력 오류로 만든다. */
        private fun invalidInput(message: String) = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

        /** 현재 상태에서 허용되지 않은 변경을 충돌 오류로 만든다. */
        private fun stateConflict() = MateException(GlobalErrorCode.RESOURCE_CONFLICT)
    }
}
