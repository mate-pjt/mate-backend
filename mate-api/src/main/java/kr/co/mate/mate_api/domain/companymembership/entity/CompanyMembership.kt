package kr.co.mate.mate_api.domain.companymembership.entity

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

class CompanyMembership(
    accountId: Long,
    companyId: Long,
    positionId: Long,
    val positionType: CompanyPositionType,
    val permissions: CompanyPermissionSet,
    version: Long,
    val joinedAt: OffsetDateTime,
    status: CompanyMembershipStatus = CompanyMembershipStatus.ACTIVE,
    endedAt: OffsetDateTime? = null,
    endedByAccountId: Long? = null,
) {
    val accountId: Long = requirePositiveId(accountId, "계정 ID")
    val companyId: Long = requirePositiveId(companyId, "회사 ID")
    var positionId: Long = requirePositiveId(positionId, "직급 ID")
        private set

    var version: Long = requirePositiveId(version, "회사 소속 version")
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
        if (
            positionType == CompanyPositionType.REPRESENTATIVE &&
            !permissions.containsAll(CompanyPermissionPresetRegistry.adminPermissions)
        ) {
            throw MateException(CompanyMembershipErrorCode.REPRESENTATIVE_PERMISSION_CONFLICT)
        }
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
        private fun requirePositiveId(
            value: Long,
            fieldName: String,
        ): Long {
            if (value <= 0L) {
                throw invalidInput("$fieldName 값은 양수여야 합니다.")
            }
            return value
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
