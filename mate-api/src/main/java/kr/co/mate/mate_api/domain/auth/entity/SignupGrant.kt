package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.SignupGrantStatus
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime
import java.util.UUID

/** 인증번호 확인 성공으로 발급된 일회용 가입 권한의 소비와 무효화를 구분한다. */
class SignupGrant(
    val verificationChallengeId: UUID,
    val email: Email,
    tokenDigest: String?,
    val issuedAt: OffsetDateTime,
    val expiresAt: OffsetDateTime,
    consumedAt: OffsetDateTime? = null,
    invalidatedAt: OffsetDateTime? = null,
) {
    var tokenDigest: String? = tokenDigest
        private set
    var consumedAt: OffsetDateTime? = consumedAt
        private set
    var invalidatedAt: OffsetDateTime? = invalidatedAt
        private set

    val status: SignupGrantStatus
        get() =
            when {
                tokenDigest != null -> SignupGrantStatus.ACTIVE
                consumedAt != null -> SignupGrantStatus.CONSUMED
                else -> SignupGrantStatus.INVALIDATED
            }

    init {
        if (!expiresAt.isAfter(issuedAt)) {
            throw invalidInput("가입 권한 만료 시각은 발급 시각보다 뒤여야 합니다.")
        }
        requireValidLifecycle()
    }

    /** Account 생성이 성공한 가입 트랜잭션에서 권한을 일회 소비한다. */
    fun consume(at: OffsetDateTime) {
        requireActive(at)
        tokenDigest = null
        consumedAt = at
    }

    /** 인증번호 확인 성공 트랜잭션에서 같은 이메일의 기존 활성 권한을 폐기한다. */
    fun invalidate(at: OffsetDateTime) {
        requireActive(at, allowExpired = true)
        tokenDigest = null
        invalidatedAt = at
    }

    /** 아직 사용할 수 있는 가입 권한인지 확인하고, 실제 가입에 사용할 때는 만료된 권한을 거부한다. */
    private fun requireActive(
        at: OffsetDateTime,
        allowExpired: Boolean = false,
    ) {
        if (status != SignupGrantStatus.ACTIVE || at.isBefore(issuedAt) || (!allowExpired && !at.isBefore(expiresAt))) {
            throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
        }
    }

    /** 토큰 검증값, 가입 사용 시각, 새 인증에 의한 폐기 시각이 서로 모순되지 않는지 검증한다. */
    private fun requireValidLifecycle() {
        val digestPresent = !tokenDigest.isNullOrBlank()
        val terminalTimes = listOfNotNull(consumedAt, invalidatedAt)
        val valid =
            when {
                digestPresent -> consumedAt == null && invalidatedAt == null
                consumedAt != null -> invalidatedAt == null
                invalidatedAt != null -> consumedAt == null
                else -> false
            }
        if (!valid || terminalTimes.any { it.isBefore(issuedAt) }) {
            throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
        }
    }

    companion object {
        /** 가입 권한 생성 시각과 만료 시각이 잘못된 경우 공통 입력 오류로 만든다. */
        private fun invalidInput(message: String) = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}
