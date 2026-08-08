package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCreateCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipLeaveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRoleChangeCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.companymembership.entity.CompanyMembership
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand as PersistenceRoleChangeCommand

@Service
@Transactional(readOnly = true)
class CompanyMembershipService(
    private val accountPort: AccountPort,
    private val membershipPort: CompanyMembershipPort,
    private val clock: Clock,
) : CompanyMembershipCommandUseCase,
    CompanyMembershipQueryUseCase {
    @Transactional
    override fun create(command: CompanyMembershipCreateCommand): CompanyMembershipResult {
        requirePositiveId(command.accountId, "계정 ID")
        requirePositiveId(command.companyId, "회사 ID")

        val account =
            accountPort.findByIdForUpdate(command.accountId)
                ?: fail(AccountErrorCode.ACCOUNT_NOT_FOUND)
        requireActive(account)
        if (!membershipPort.lockCompany(command.companyId)) {
            fail(CompanyErrorCode.COMPANY_NOT_FOUND)
        }
        if (membershipPort.findActiveByAccountId(command.accountId) != null) {
            fail(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS)
        }

        val now = OffsetDateTime.now(clock)
        val membership =
            CompanyMembership(
                accountId = command.accountId,
                companyId = command.companyId,
                role = command.role,
                jobTitle = command.jobTitle,
                department = command.department,
                joinedAt = now,
            )

        return try {
            membershipPort
                .insert(
                    CompanyMembershipInsertCommand(
                        accountId = membership.accountId,
                        companyId = membership.companyId,
                        role = membership.role,
                        jobTitle = membership.jobTitle,
                        department = membership.department,
                        joinedAt = now,
                        createdAt = now,
                    ),
                ).toResult()
        } catch (exception: ActiveCompanyMembershipConflictException) {
            fail(CompanyMembershipErrorCode.ACTIVE_COMPANY_MEMBERSHIP_EXISTS, exception)
        }
    }

    @Transactional
    override fun changeRole(command: CompanyMembershipRoleChangeCommand): CompanyMembershipResult {
        requirePositiveId(command.actorAccountId, "행위자 계정 ID")
        val target = lockTarget(command.membershipId)
        requireAdmin(command.actorAccountId, target.companyId)

        val membership = target.toDomain()
        if (!membership.changeRole(command.nextRole)) {
            return target.toResult()
        }
        if (
            target.role == CompanyRole.ADMIN &&
            command.nextRole != CompanyRole.ADMIN &&
            membershipPort.countActiveAdmins(target.companyId) <= 1
        ) {
            fail(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }

        val now = OffsetDateTime.now(clock)
        val updated =
            membershipPort.changeRole(
                PersistenceRoleChangeCommand(
                    membershipId = target.id,
                    expectedRole = target.role,
                    nextRole = command.nextRole,
                    updatedAt = now,
                ),
            )
        if (!updated) {
            fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
        }
        return target.toResult(membership, now)
    }

    @Transactional
    override fun leave(command: CompanyMembershipLeaveCommand): CompanyMembershipResult {
        requirePositiveId(command.actorAccountId, "행위자 계정 ID")
        val target = lockTarget(command.membershipId)
        if (target.accountId != command.actorAccountId) {
            fail(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        }
        when (target.status) {
            CompanyMembershipStatus.LEFT -> return target.toResult()
            CompanyMembershipStatus.REMOVED -> fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
            CompanyMembershipStatus.ACTIVE -> Unit
        }

        requireActiveAccount(command.actorAccountId)
        requireAnotherAdminIfEndingAdmin(target)
        val now = OffsetDateTime.now(clock)
        val membership = target.toDomain()
        check(membership.end(CompanyMembershipStatus.LEFT, now, command.actorAccountId))

        if (!membershipPort.end(target.toEndCommand(membership, now))) {
            fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
        }
        return target.toResult(membership, now)
    }

    @Transactional
    override fun remove(command: CompanyMembershipRemoveCommand): CompanyMembershipResult {
        requirePositiveId(command.actorAccountId, "행위자 계정 ID")
        val target = lockTarget(command.membershipId)
        if (target.accountId == command.actorAccountId) {
            fail(CompanyMembershipErrorCode.SELF_REMOVE_FORBIDDEN)
        }
        requireAdmin(command.actorAccountId, target.companyId)
        when (target.status) {
            CompanyMembershipStatus.REMOVED -> return target.toResult()
            CompanyMembershipStatus.LEFT -> fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
            CompanyMembershipStatus.ACTIVE -> Unit
        }

        requireAnotherAdminIfEndingAdmin(target)
        val now = OffsetDateTime.now(clock)
        val membership = target.toDomain()
        check(membership.end(CompanyMembershipStatus.REMOVED, now, command.actorAccountId))

        if (!membershipPort.end(target.toEndCommand(membership, now))) {
            fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
        }
        return target.toResult(membership, now)
    }

    override fun findActive(accountId: Long): CompanyMembershipResult? {
        requirePositiveId(accountId, "계정 ID")
        return membershipPort.findActiveByAccountId(accountId)?.toResult()
    }

    override fun requireRole(
        accountId: Long,
        requiredRole: CompanyRole,
    ): CompanyMembershipResult {
        requirePositiveId(accountId, "계정 ID")
        requireActiveAccount(accountId)
        val membership =
            membershipPort.findActiveByAccountId(accountId)
                ?: fail(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        if (!membership.role.includes(requiredRole)) {
            fail(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        }
        return membership.toResult()
    }

    private fun lockTarget(membershipId: Long): CompanyMembershipRecord {
        requirePositiveId(membershipId, "회사 소속 ID")
        val hint =
            membershipPort.findById(membershipId)
                ?: fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_NOT_FOUND)
        if (!membershipPort.lockCompany(hint.companyId)) {
            fail(CompanyErrorCode.COMPANY_NOT_FOUND)
        }
        val locked =
            membershipPort.findByIdForUpdate(membershipId)
                ?: fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
        if (locked.companyId != hint.companyId) {
            fail(CompanyMembershipErrorCode.COMPANY_MEMBERSHIP_STATE_CONFLICT)
        }
        return locked
    }

    private fun requireAdmin(
        actorAccountId: Long,
        companyId: Long,
    ) {
        requireActiveAccount(actorAccountId)
        val actorMembership =
            membershipPort.findActiveByAccountId(actorAccountId)
                ?: fail(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        if (actorMembership.companyId != companyId || !actorMembership.role.includes(CompanyRole.ADMIN)) {
            fail(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        }
    }

    private fun requireActiveAccount(accountId: Long): AccountRecord {
        val account = accountPort.findById(accountId) ?: fail(AccountErrorCode.ACCOUNT_NOT_FOUND)
        requireActive(account)
        return account
    }

    private fun requireActive(account: AccountRecord) {
        if (account.status != AccountStatus.ACTIVE) {
            fail(AccountErrorCode.ACCOUNT_NOT_ACTIVE)
        }
    }

    private fun requireAnotherAdminIfEndingAdmin(target: CompanyMembershipRecord) {
        if (target.role == CompanyRole.ADMIN && membershipPort.countActiveAdmins(target.companyId) <= 1) {
            fail(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        }
    }

    private fun CompanyMembershipRecord.toDomain(): CompanyMembership =
        CompanyMembership(
            accountId = accountId,
            companyId = companyId,
            role = role,
            jobTitle = jobTitle,
            department = department,
            status = status,
            joinedAt = joinedAt,
            endedAt = endedAt,
            endedByAccountId = endedByAccountId,
        )

    private fun CompanyMembershipRecord.toEndCommand(
        membership: CompanyMembership,
        updatedAt: OffsetDateTime,
    ): CompanyMembershipEndCommand =
        CompanyMembershipEndCommand(
            membershipId = id,
            joinedAt = joinedAt,
            targetStatus = membership.status,
            endedAt = requireNotNull(membership.endedAt),
            endedByAccountId = requireNotNull(membership.endedByAccountId),
            updatedAt = updatedAt,
        )

    private fun CompanyMembershipRecord.toResult(
        membership: CompanyMembership = toDomain(),
        resultUpdatedAt: OffsetDateTime = updatedAt,
    ): CompanyMembershipResult =
        CompanyMembershipResult(
            id = id,
            accountId = membership.accountId,
            companyId = membership.companyId,
            role = membership.role,
            jobTitle = membership.jobTitle,
            department = membership.department,
            status = membership.status,
            joinedAt = membership.joinedAt,
            endedAt = membership.endedAt,
            endedByAccountId = membership.endedByAccountId,
            createdAt = createdAt,
            updatedAt = resultUpdatedAt,
        )

    private fun requirePositiveId(
        value: Long,
        fieldName: String,
    ) {
        if (value <= 0L) {
            fail(GlobalErrorCode.INVALID_INPUT_VALUE, "$fieldName 값은 양수여야 합니다.")
        }
    }

    private fun fail(
        errorCode: ErrorCode,
        detail: String? = null,
    ): Nothing = throw if (detail == null) MateException(errorCode) else MateException(errorCode, detail)

    private fun fail(
        errorCode: ErrorCode,
        cause: Throwable,
    ): Nothing {
        val exception = MateException(errorCode)
        exception.initCause(cause)
        throw exception
    }
}
