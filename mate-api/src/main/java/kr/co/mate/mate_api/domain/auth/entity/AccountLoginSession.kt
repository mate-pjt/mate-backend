package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.auth.enums.AccountLoginSessionRevokeReason
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime
import java.util.UUID

/** Account의 단일 WEB refresh session과 폐기 이력을 관리한다. */
class AccountLoginSession(
    accountId: Long,
    val clientType: AuthClientType,
    refreshTokenDigest: String?,
    val refreshExpiresAt: OffsetDateTime,
    lastRefreshedAt: OffsetDateTime,
    revokedAt: OffsetDateTime? = null,
    revokeReason: AccountLoginSessionRevokeReason? = null,
    replacedBySessionId: UUID? = null,
    val createdAt: OffsetDateTime,
) {
    val accountId: Long = accountId.requirePositive()
    var refreshTokenDigest: String? = refreshTokenDigest
        private set
    var lastRefreshedAt: OffsetDateTime = lastRefreshedAt
        private set
    var revokedAt: OffsetDateTime? = revokedAt
        private set
    var revokeReason: AccountLoginSessionRevokeReason? = revokeReason
        private set
    var replacedBySessionId: UUID? = replacedBySessionId
        private set

    init {
        if (!refreshExpiresAt.isAfter(createdAt) || lastRefreshedAt.isBefore(createdAt) || !lastRefreshedAt.isBefore(refreshExpiresAt)) {
            throw invalidInput("로그인 세션 시각 범위가 올바르지 않습니다.")
        }
        requireValidLifecycle()
    }

    /** 세션의 최종 만료 시각은 유지하면서 현재 refresh 토큰과 검증값만 새 값으로 교체한다. */
    fun rotateRefreshToken(
        nextDigest: String,
        refreshedAt: OffsetDateTime,
    ) {
        if (refreshedAt.isBefore(lastRefreshedAt)) {
            throw invalidInput("refresh 회전 시각은 이전 회전 시각보다 빠를 수 없습니다.")
        }
        requireActiveAt(refreshedAt)
        if (nextDigest.isBlank()) {
            throw invalidInput("refresh token digest는 필수입니다.")
        }
        refreshTokenDigest = nextDigest
        lastRefreshedAt = refreshedAt
    }

    /** 주어진 시각에 미폐기 상태이고 절대 만료 전인지 판정한다. */
    fun isActiveAt(at: OffsetDateTime): Boolean = hasRefreshCredential() && !at.isBefore(createdAt) && at.isBefore(refreshExpiresAt)

    /** 세션을 다시 사용할 수 없게 폐기하고 refresh 토큰 검증값을 제거한다. */
    fun revoke(
        reason: AccountLoginSessionRevokeReason,
        revokedAt: OffsetDateTime,
        replacedBySessionId: UUID? = null,
    ) {
        if (!hasRefreshCredential() || revokedAt.isBefore(lastRefreshedAt)) {
            throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
        }
        val replacementMatches =
            if (reason == AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN) {
                replacedBySessionId != null
            } else {
                replacedBySessionId == null
            }
        if (!replacementMatches) {
            throw invalidInput("세션 교체 ID와 폐기 사유가 일치하지 않습니다.")
        }
        refreshTokenDigest = null
        this.revokedAt = revokedAt
        revokeReason = reason
        this.replacedBySessionId = replacedBySessionId
    }

    /** refresh 회전 시점에 session이 생성 이후·절대 만료 이전이며 미폐기인지 검증한다. */
    private fun requireActiveAt(at: OffsetDateTime) {
        if (!isActiveAt(at)) {
            throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
        }
    }

    /** refresh 토큰 검증값이 있고 폐기 시각이 없는 사용 가능한 세션인지 판정한다. */
    private fun hasRefreshCredential(): Boolean = refreshTokenDigest != null && revokedAt == null

    /** 활성 또는 폐기 상태에 맞게 refresh 토큰 검증값, 폐기 사유와 대체 세션 ID가 구성됐는지 검증한다. */
    private fun requireValidLifecycle() {
        val currentRefreshTokenDigest = refreshTokenDigest
        val currentRevokedAt = revokedAt
        val digestPresent = !currentRefreshTokenDigest.isNullOrBlank()
        val replacementMatches =
            when (revokeReason) {
                AccountLoginSessionRevokeReason.REPLACED_BY_NEW_LOGIN -> replacedBySessionId != null
                null -> replacedBySessionId == null
                else -> replacedBySessionId == null
            }
        val valid =
            if (digestPresent) {
                currentRevokedAt == null && revokeReason == null && replacedBySessionId == null
            } else {
                currentRevokedAt != null &&
                    !currentRevokedAt.isBefore(lastRefreshedAt) &&
                    revokeReason != null &&
                    replacementMatches
            }
        if (!valid) {
            throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)
        }
    }

    companion object {
        /** Account 식별자가 영속 ID 범위인 양수인지 검증한다. */
        private fun Long.requirePositive(): Long {
            if (this <= 0L) {
                throw invalidInput("계정 ID는 양수여야 합니다.")
            }
            return this
        }

        /** session 생성·회전 입력값 위반을 공통 입력 오류로 만든다. */
        private fun invalidInput(message: String) = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
    }
}
