package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipRoleChangeCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymembership.entity.CompanyMembership
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMembershipsRecord as JooqCompanyMembershipRecord

@Repository
class CompanyMembershipPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipPort {
    override fun lockCompany(companyId: Long): Boolean {
        requirePositiveId(companyId, "회사 ID")

        return dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null
    }

    override fun findActiveByAccountId(accountId: Long): CompanyMembershipRecord? {
        requirePositiveId(accountId, "계정 ID")

        return dsl
            .selectFrom(COMPANY_MEMBERSHIPS)
            .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .fetchOne()
            ?.toCompanyMembershipRecord()
    }

    override fun findById(membershipId: Long): CompanyMembershipRecord? {
        requirePositiveId(membershipId, "회사 소속 ID")

        return dsl
            .selectFrom(COMPANY_MEMBERSHIPS)
            .where(COMPANY_MEMBERSHIPS.ID.eq(membershipId))
            .fetchOne()
            ?.toCompanyMembershipRecord()
    }

    override fun findByIdForUpdate(membershipId: Long): CompanyMembershipRecord? {
        requirePositiveId(membershipId, "회사 소속 ID")

        return dsl
            .selectFrom(COMPANY_MEMBERSHIPS)
            .where(COMPANY_MEMBERSHIPS.ID.eq(membershipId))
            .forUpdate()
            .fetchOne()
            ?.toCompanyMembershipRecord()
    }

    override fun countActiveAdmins(companyId: Long): Int {
        requirePositiveId(companyId, "회사 ID")

        return dsl.fetchCount(
            COMPANY_MEMBERSHIPS,
            COMPANY_MEMBERSHIPS.COMPANY_ID
                .eq(companyId)
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANY_MEMBERSHIPS.ROLE.eq(CompanyRole.ADMIN.name)),
        )
    }

    override fun insert(command: CompanyMembershipInsertCommand): CompanyMembershipRecord {
        val membership =
            CompanyMembership(
                accountId = command.accountId,
                companyId = command.companyId,
                role = command.role,
                joinedAt = command.joinedAt,
                jobTitle = command.jobTitle,
                department = command.department,
            )

        try {
            return dsl
                .insertInto(COMPANY_MEMBERSHIPS)
                .set(COMPANY_MEMBERSHIPS.ACCOUNT_ID, membership.accountId)
                .set(COMPANY_MEMBERSHIPS.COMPANY_ID, membership.companyId)
                .set(COMPANY_MEMBERSHIPS.ROLE, membership.role.name)
                .set(COMPANY_MEMBERSHIPS.JOB_TITLE, membership.jobTitle)
                .set(COMPANY_MEMBERSHIPS.DEPARTMENT, membership.department)
                .set(COMPANY_MEMBERSHIPS.STATUS, membership.status.name)
                .set(COMPANY_MEMBERSHIPS.JOINED_AT, membership.joinedAt)
                .set(COMPANY_MEMBERSHIPS.ENDED_AT, membership.endedAt)
                .set(COMPANY_MEMBERSHIPS.ENDED_BY_ACCOUNT_ID, membership.endedByAccountId)
                .set(COMPANY_MEMBERSHIPS.CREATED_AT, command.createdAt)
                .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.createdAt)
                .returning()
                .fetchOne()
                ?.toCompanyMembershipRecord()
                ?: persistenceError(
                    "회사 소속 저장 결과를 반환받지 못했습니다. accountId=${command.accountId}, companyId=${command.companyId}",
                )
        } catch (exception: DataIntegrityViolationException) {
            if (exception.postgresConstraintName() == ACTIVE_ACCOUNT_UNIQUE_CONSTRAINT) {
                throw ActiveCompanyMembershipConflictException(command.accountId, exception)
            }
            throw exception
        }
    }

    override fun changeRole(command: CompanyMembershipRoleChangeCommand): Boolean {
        requirePositiveId(command.membershipId, "회사 소속 ID")
        val requestedChange =
            CompanyMembership(
                accountId = VALIDATION_ID,
                companyId = VALIDATION_ID,
                role = command.expectedRole,
                joinedAt = command.updatedAt,
            )
        if (!requestedChange.changeRole(command.nextRole)) {
            return false
        }

        val affectedRows =
            dsl
                .update(COMPANY_MEMBERSHIPS)
                .set(COMPANY_MEMBERSHIPS.ROLE, command.nextRole.name)
                .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.updatedAt)
                .where(COMPANY_MEMBERSHIPS.ID.eq(command.membershipId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANY_MEMBERSHIPS.ROLE.eq(command.expectedRole.name))
                .execute()

        return affectedRows.toChangeResult("회사 소속 역할 변경", command.membershipId)
    }

    override fun end(command: CompanyMembershipEndCommand): Boolean {
        requirePositiveId(command.membershipId, "회사 소속 ID")
        CompanyMembership(
            accountId = VALIDATION_ID,
            companyId = VALIDATION_ID,
            role = CompanyRole.VIEWER,
            joinedAt = command.joinedAt,
        ).end(
            targetStatus = command.targetStatus,
            endedAt = command.endedAt,
            endedByAccountId = command.endedByAccountId,
        )

        val affectedRows =
            dsl
                .update(COMPANY_MEMBERSHIPS)
                .set(COMPANY_MEMBERSHIPS.STATUS, command.targetStatus.name)
                .set(COMPANY_MEMBERSHIPS.ENDED_AT, command.endedAt)
                .set(COMPANY_MEMBERSHIPS.ENDED_BY_ACCOUNT_ID, command.endedByAccountId)
                .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.updatedAt)
                .where(COMPANY_MEMBERSHIPS.ID.eq(command.membershipId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANY_MEMBERSHIPS.JOINED_AT.eq(command.joinedAt))
                .execute()

        return affectedRows.toChangeResult("회사 소속 종료", command.membershipId)
    }

    private fun JooqCompanyMembershipRecord.toCompanyMembershipRecord(): CompanyMembershipRecord =
        try {
            val membership =
                CompanyMembership(
                    accountId = required(accountId, "저장된 회사 소속 계정 ID가 없습니다."),
                    companyId = required(companyId, "저장된 회사 소속 회사 ID가 없습니다."),
                    role = required(role, "저장된 회사 소속 역할이 없습니다.").toCompanyRole(),
                    jobTitle = jobTitle,
                    department = department,
                    status = required(status, "저장된 회사 소속 상태가 없습니다.").toCompanyMembershipStatus(),
                    joinedAt = required(joinedAt, "저장된 회사 소속 가입 시각이 없습니다."),
                    endedAt = endedAt,
                    endedByAccountId = endedByAccountId,
                )

            CompanyMembershipRecord(
                id = required(id, "저장된 회사 소속 ID가 없습니다."),
                accountId = membership.accountId,
                companyId = membership.companyId,
                role = membership.role,
                jobTitle = membership.jobTitle,
                department = membership.department,
                status = membership.status,
                joinedAt = membership.joinedAt,
                endedAt = membership.endedAt,
                endedByAccountId = membership.endedByAccountId,
                createdAt = required(createdAt, "저장된 회사 소속 생성 시각이 없습니다."),
                updatedAt = required(updatedAt, "저장된 회사 소속 수정 시각이 없습니다."),
            )
        } catch (exception: Exception) {
            persistenceError("저장된 회사 소속 데이터가 도메인 규칙과 일치하지 않습니다. id=$id", exception)
        }

    private fun String.toCompanyRole(): CompanyRole = CompanyRole.valueOf(this)

    private fun String.toCompanyMembershipStatus(): CompanyMembershipStatus = CompanyMembershipStatus.valueOf(this)

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: throw IllegalStateException(message)

    private fun requirePositiveId(
        value: Long,
        fieldName: String,
    ) {
        if (value <= 0L) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "$fieldName 값은 양수여야 합니다.")
        }
    }

    private fun Int.toChangeResult(
        operation: String,
        membershipId: Long,
    ): Boolean =
        when (this) {
            0 -> false
            1 -> true
            else -> persistenceError("$operation 작업이 둘 이상의 행에 적용되었습니다. membershipId=$membershipId, rows=$this")
        }

    private fun DataIntegrityViolationException.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) {
                return current.serverErrorMessage?.constraint
            }
            current = current.cause
        }
        return null
    }

    private fun persistenceError(
        message: String,
        cause: Throwable? = null,
    ): Nothing {
        val exception = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
        if (cause != null) {
            exception.initCause(cause)
        }
        throw exception
    }

    companion object {
        private const val VALIDATION_ID = 1L
        private const val ACTIVE_ACCOUNT_UNIQUE_CONSTRAINT = "uq_company_memberships_active_account"
    }
}
