package kr.co.mate.mate_api.domain.companymembership.entity

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

class CompanyMembership(
    accountId: Long,
    companyId: Long,
    role: CompanyRole,
    val joinedAt: OffsetDateTime,
    jobTitle: String? = null,
    department: String? = null,
    status: CompanyMembershipStatus = CompanyMembershipStatus.ACTIVE,
    endedAt: OffsetDateTime? = null,
    endedByAccountId: Long? = null,
) {
    val accountId: Long = requirePositiveId(accountId, "계정 ID")
    val companyId: Long = requirePositiveId(companyId, "회사 ID")
    val jobTitle: String? = normalizeOptional(jobTitle, "직책")
    val department: String? = normalizeOptional(department, "부서")

    var role: CompanyRole = role
        private set

    var status: CompanyMembershipStatus = status
        private set

    var endedAt: OffsetDateTime? = endedAt
        private set

    var endedByAccountId: Long? = endedByAccountId
        private set

    init {
        endedByAccountId?.let { requirePositiveId(it, "종료 처리 계정 ID") }
        endedAt?.let { requireValidEndTime(it) }
        requireValidLifecycle(status, endedAt, endedByAccountId)
    }

    fun changeRole(nextRole: CompanyRole): Boolean {
        if (status != CompanyMembershipStatus.ACTIVE) {
            throw MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_ACTIVE)
        }
        if (role == nextRole) {
            return false
        }

        role = nextRole
        return true
    }

    fun end(
        targetStatus: CompanyMembershipStatus,
        endedAt: OffsetDateTime,
        endedByAccountId: Long,
    ): Boolean {
        if (targetStatus == CompanyMembershipStatus.ACTIVE) {
            throw stateConflict()
        }
        val validatedEndedByAccountId = requirePositiveId(endedByAccountId, "종료 처리 계정 ID")
        requireValidEndTime(endedAt)

        if (status == targetStatus) {
            return false
        }
        if (status != CompanyMembershipStatus.ACTIVE) {
            throw stateConflict()
        }

        status = targetStatus
        this.endedAt = endedAt
        this.endedByAccountId = validatedEndedByAccountId
        return true
    }

    private fun requireValidEndTime(endedAt: OffsetDateTime) {
        if (endedAt.isBefore(joinedAt)) {
            throw invalidInput("소속 종료 시각은 가입 시각보다 빠를 수 없습니다.")
        }
    }

    companion object {
        private const val MAX_OPTIONAL_TEXT_LENGTH = 30

        private fun requirePositiveId(
            value: Long,
            fieldName: String,
        ): Long {
            if (value <= 0L) {
                throw invalidInput("$fieldName 값은 양수여야 합니다.")
            }
            return value
        }

        private fun normalizeOptional(
            value: String?,
            fieldName: String,
        ): String? {
            if (value == null) {
                return null
            }

            val normalized = value.trim()
            if (normalized.isEmpty() || normalized.length > MAX_OPTIONAL_TEXT_LENGTH) {
                throw invalidInput("$fieldName 값은 1자 이상 30자 이하여야 합니다.")
            }
            return normalized
        }

        private fun requireValidLifecycle(
            status: CompanyMembershipStatus,
            endedAt: OffsetDateTime?,
            endedByAccountId: Long?,
        ) {
            val valid =
                when (status) {
                    CompanyMembershipStatus.ACTIVE -> endedAt == null && endedByAccountId == null
                    CompanyMembershipStatus.LEFT,
                    CompanyMembershipStatus.REMOVED,
                    -> endedAt != null && endedByAccountId != null
                }

            if (!valid) {
                throw stateConflict()
            }
        }

        private fun invalidInput(message: String): MateException = MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

        private fun stateConflict(): MateException = MateException(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
    }
}
