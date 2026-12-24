package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipEndCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPermissionReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipPositionChangeCommand
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipStateReplaceCommand
import kr.co.mate.mate_api.application.port.out.companymembership.exception.ActiveCompanyMembershipConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.companymembership.entity.CompanyMembership
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMembershipsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** Membership row와 실제 position·permission snapshot만 읽고 원자 저장 primitive를 제공한다. */
@Repository
class CompanyMembershipPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipPort {
    private val permissionCodes =
        DSL
            .multiset(
                DSL
                    .select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                    .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                    .orderBy(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE),
            ).convertFrom { rows -> rows.mapNotNull { it.value1() } }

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
        return findOne(
            COMPANY_MEMBERSHIPS.ACCOUNT_ID
                .eq(accountId)
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name)),
        )
    }

    override fun findById(membershipId: Long): CompanyMembershipRecord? {
        requirePositiveId(membershipId, "회사 소속 ID")
        return findOne(COMPANY_MEMBERSHIPS.ID.eq(membershipId))
    }

    override fun countActiveRepresentatives(companyId: Long): Int {
        requirePositiveId(companyId, "회사 ID")
        return dsl
            .selectCount()
            .from(COMPANY_MEMBERSHIPS)
            .join(COMPANY_POSITIONS)
            .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
            .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.REPRESENTATIVE.name))
            .fetchOne(0, Int::class.java) ?: 0
    }

    override fun findByIdForUpdate(membershipId: Long): CompanyMembershipRecord? {
        requirePositiveId(membershipId, "회사 소속 ID")
        val membership =
            dsl
                .selectFrom(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.ID.eq(membershipId))
                .forUpdate()
                .fetchOne()
                ?: return null
        return map(membership, loadPosition(membership), loadPermissions(membershipId))
    }

    override fun countActiveAdmins(companyId: Long): Int = countActiveAdmins(companyId, DSL.noCondition())

    override fun countActiveAdminsExcept(
        companyId: Long,
        membershipId: Long,
    ): Int = countActiveAdmins(companyId, COMPANY_MEMBERSHIPS.ID.ne(membershipId))

    private fun countActiveAdmins(
        companyId: Long,
        scope: Condition,
    ): Int {
        requirePositiveId(companyId, "회사 ID")
        val permissionCount =
            DSL
                .selectCount()
                .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                .asField<Int>()
        // 진행 중 이어받기 검토와 기존 구성원 목록을 현재 소속 행에 연결해, 한 SQL에서 미반영 소속만 제외한다.
        val awaitingMembershipApplication =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(COMPANY_MERGE_MEMBER_DECISIONS)
                    .join(COMPANY_MERGE_CASES)
                    .on(COMPANY_MERGE_CASES.ID.eq(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID))
                    .where(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                    .and(COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                    .and(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                    .and(COMPANY_MERGE_CASES.TYPE.eq(CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name))
                    .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name)),
            )
        return dsl.fetchCount(
            COMPANY_MEMBERSHIPS,
            COMPANY_MEMBERSHIPS.COMPANY_ID
                .eq(companyId)
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(permissionCount.eq(CompanyPermission.entries.size))
                .and(awaitingMembershipApplication.not())
                .and(scope),
        )
    }

    @Transactional
    override fun insert(command: CompanyMembershipInsertCommand): CompanyMembershipRecord {
        val position = requireActivePosition(command.positionId, command.companyId)
        try {
            val id =
                dsl
                    .insertInto(COMPANY_MEMBERSHIPS)
                    .set(COMPANY_MEMBERSHIPS.ACCOUNT_ID, command.accountId)
                    .set(COMPANY_MEMBERSHIPS.COMPANY_ID, command.companyId)
                    .set(COMPANY_MEMBERSHIPS.POSITION_ID, position[COMPANY_POSITIONS.ID])
                    .set(COMPANY_MEMBERSHIPS.VERSION, 1L)
                    .set(COMPANY_MEMBERSHIPS.STATUS, CompanyMembershipStatus.ACTIVE.name)
                    .set(COMPANY_MEMBERSHIPS.JOINED_AT, command.joinedAt)
                    .set(COMPANY_MEMBERSHIPS.CREATED_AT, command.createdAt)
                    .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.createdAt)
                    .returning(COMPANY_MEMBERSHIPS.ID)
                    .fetchOne(COMPANY_MEMBERSHIPS.ID)
                    ?: persistenceError("회사 소속 저장 결과를 반환받지 못했습니다.")
            insertPermissions(id, command.permissions, command.createdAt)
            return findById(id) ?: persistenceError("저장한 회사 소속을 다시 읽을 수 없습니다. membershipId=$id")
        } catch (exception: DataIntegrityViolationException) {
            if (exception.postgresConstraintName() == ACTIVE_ACCOUNT_UNIQUE_CONSTRAINT) {
                throw ActiveCompanyMembershipConflictException(command.accountId, exception)
            }
            throw safeWriteError(
                "회사 소속 저장에 실패했습니다. companyId=${command.companyId}, positionId=${command.positionId}",
            )
        } catch (_: DataAccessException) {
            throw safeWriteError(
                "회사 소속 저장에 실패했습니다. companyId=${command.companyId}, positionId=${command.positionId}",
            )
        }
    }

    @Transactional
    override fun replacePermissions(command: CompanyMembershipPermissionReplaceCommand): Boolean {
        try {
            val updated =
                dsl
                    .update(COMPANY_MEMBERSHIPS)
                    .set(COMPANY_MEMBERSHIPS.VERSION, COMPANY_MEMBERSHIPS.VERSION.plus(1L))
                    .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.updatedAt)
                    .where(COMPANY_MEMBERSHIPS.ID.eq(command.membershipId))
                    .and(COMPANY_MEMBERSHIPS.VERSION.eq(command.expectedVersion))
                    .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                    .execute()
            if (updated == 0) return false
            if (updated != 1) persistenceError("회사 소속 권한 version 변경이 둘 이상의 행에 적용되었습니다.")
            dsl
                .deleteFrom(COMPANY_MEMBERSHIP_PERMISSIONS)
                .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(command.membershipId))
                .execute()
            insertPermissions(command.membershipId, command.permissions, command.updatedAt)
            return true
        } catch (_: DataAccessException) {
            throw safeWriteError("회사 소속 권한 저장에 실패했습니다. membershipId=${command.membershipId}")
        }
    }

    override fun changePosition(command: CompanyMembershipPositionChangeCommand): Boolean {
        val updated =
            dsl
                .update(COMPANY_MEMBERSHIPS)
                .set(COMPANY_MEMBERSHIPS.POSITION_ID, command.positionId)
                .set(COMPANY_MEMBERSHIPS.VERSION, COMPANY_MEMBERSHIPS.VERSION.plus(1L))
                .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.updatedAt)
                .where(COMPANY_MEMBERSHIPS.ID.eq(command.membershipId))
                .and(COMPANY_MEMBERSHIPS.VERSION.eq(command.expectedVersion))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .execute()
        return updated.toChangeResult("회사 소속 직급 변경", command.membershipId)
    }

    @Transactional
    override fun replaceState(command: CompanyMembershipStateReplaceCommand): Boolean {
        try {
            val updated =
                dsl
                    .update(COMPANY_MEMBERSHIPS)
                    .set(COMPANY_MEMBERSHIPS.POSITION_ID, command.positionId)
                    .set(COMPANY_MEMBERSHIPS.VERSION, COMPANY_MEMBERSHIPS.VERSION.plus(1L))
                    .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.updatedAt)
                    .where(COMPANY_MEMBERSHIPS.ID.eq(command.membershipId))
                    .and(COMPANY_MEMBERSHIPS.VERSION.eq(command.expectedVersion))
                    .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                    .execute()
            if (updated == 0) return false
            if (updated != 1) persistenceError("회사 소속 state 변경이 둘 이상의 행에 적용되었습니다.")
            dsl
                .deleteFrom(COMPANY_MEMBERSHIP_PERMISSIONS)
                .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(command.membershipId))
                .execute()
            insertPermissions(command.membershipId, command.permissions, command.updatedAt)
            return true
        } catch (_: DataAccessException) {
            throw safeWriteError(
                "회사 소속 상태 저장에 실패했습니다. membershipId=${command.membershipId}, positionId=${command.positionId}",
            )
        }
    }

    override fun end(command: CompanyMembershipEndCommand): Boolean {
        val updated =
            dsl
                .update(COMPANY_MEMBERSHIPS)
                .set(COMPANY_MEMBERSHIPS.STATUS, command.targetStatus.name)
                .set(COMPANY_MEMBERSHIPS.ENDED_AT, command.endedAt)
                .set(COMPANY_MEMBERSHIPS.ENDED_BY_ACCOUNT_ID, command.endedByAccountId)
                .set(COMPANY_MEMBERSHIPS.VERSION, COMPANY_MEMBERSHIPS.VERSION.plus(1L))
                .set(COMPANY_MEMBERSHIPS.UPDATED_AT, command.updatedAt)
                .where(COMPANY_MEMBERSHIPS.ID.eq(command.membershipId))
                .and(COMPANY_MEMBERSHIPS.VERSION.eq(command.expectedVersion))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .execute()
        return updated.toChangeResult("회사 소속 종료", command.membershipId)
    }

    private fun findOne(condition: Condition): CompanyMembershipRecord? {
        val record =
            dsl
                .select(COMPANY_MEMBERSHIPS.asterisk(), COMPANY_POSITIONS.asterisk(), permissionCodes)
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .where(condition)
                .fetchOne()
                ?: return null
        val membership = record.into(COMPANY_MEMBERSHIPS)
        val permissions =
            try {
                CompanyPermissionSet.fromCodes(record[permissionCodes])
            } catch (exception: Exception) {
                persistenceError("저장된 회사 권한이 registry와 일치하지 않습니다.", exception)
            }
        return map(membership, record, permissions)
    }

    private fun loadPosition(membership: CompanyMembershipsRecord): Record =
        dsl
            .selectFrom(COMPANY_POSITIONS)
            .where(COMPANY_POSITIONS.ID.eq(required(membership.positionId, "소속 직급 ID가 없습니다.")))
            .and(COMPANY_POSITIONS.COMPANY_ID.eq(required(membership.companyId, "소속 회사 ID가 없습니다.")))
            .fetchOne() ?: persistenceError("소속 직급을 읽을 수 없습니다.")

    private fun loadPermissions(membershipId: Long): CompanyPermissionSet =
        try {
            CompanyPermissionSet.fromCodes(
                dsl
                    .select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                    .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(membershipId))
                    .orderBy(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .fetch(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .filterNotNull(),
            )
        } catch (exception: Exception) {
            persistenceError("저장된 회사 권한이 registry와 일치하지 않습니다. membershipId=$membershipId", exception)
        }

    private fun map(
        membership: CompanyMembershipsRecord,
        position: Record,
        permissions: CompanyPermissionSet,
    ): CompanyMembershipRecord =
        try {
            val domain =
                CompanyMembership(
                    accountId = required(membership.accountId, "소속 계정 ID가 없습니다."),
                    companyId = required(membership.companyId, "소속 회사 ID가 없습니다."),
                    positionId = required(membership.positionId, "소속 직급 ID가 없습니다."),
                    positionType = required(position[COMPANY_POSITIONS.TYPE], "직급 유형이 없습니다.").toPositionType(),
                    permissions = permissions,
                    version = required(membership.version, "소속 version이 없습니다."),
                    status = required(membership.status, "소속 상태가 없습니다.").toMembershipStatus(),
                    joinedAt = required(membership.joinedAt, "소속 가입 시각이 없습니다."),
                    endedAt = membership.endedAt,
                    endedByAccountId = membership.endedByAccountId,
                )
            CompanyMembershipRecord(
                id = required(membership.id, "소속 ID가 없습니다."),
                accountId = domain.accountId,
                companyId = domain.companyId,
                positionId = domain.positionId,
                positionName = required(position[COMPANY_POSITIONS.NAME], "직급 이름이 없습니다."),
                positionType = domain.positionType,
                permissions = domain.permissions,
                version = domain.version,
                status = domain.status,
                joinedAt = domain.joinedAt,
                endedAt = domain.endedAt,
                endedByAccountId = domain.endedByAccountId,
                createdAt = required(membership.createdAt, "소속 생성 시각이 없습니다."),
                updatedAt = required(membership.updatedAt, "소속 수정 시각이 없습니다."),
            )
        } catch (exception: Exception) {
            persistenceError("저장된 회사 소속 데이터가 도메인 규칙과 일치하지 않습니다.", exception)
        }

    private fun requireActivePosition(
        positionId: Long,
        companyId: Long,
    ): Record =
        dsl
            .selectFrom(COMPANY_POSITIONS)
            .where(COMPANY_POSITIONS.ID.eq(positionId))
            .and(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
            .and(COMPANY_POSITIONS.DELETED_AT.isNull)
            .fetchOne() ?: persistenceError("활성 직급을 찾을 수 없습니다.")

    private fun insertPermissions(
        membershipId: Long,
        permissions: CompanyPermissionSet,
        createdAt: OffsetDateTime,
    ) {
        val queries =
            permissions.toSet().sortedBy { it.name }.map { permission ->
                dsl
                    .insertInto(COMPANY_MEMBERSHIP_PERMISSIONS)
                    .set(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID, membershipId)
                    .set(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE, permission.name)
                    .set(COMPANY_MEMBERSHIP_PERMISSIONS.CREATED_AT, createdAt)
            }
        if (queries.isEmpty()) persistenceError("회사 소속 권한은 비어 있을 수 없습니다.")
        dsl.batch(queries).execute()
    }

    private fun String.toMembershipStatus(): CompanyMembershipStatus = CompanyMembershipStatus.valueOf(this)

    private fun String.toPositionType(): CompanyPositionType = CompanyPositionType.valueOf(this)

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: throw IllegalStateException(message)

    private fun requirePositiveId(
        value: Long,
        fieldName: String,
    ) {
        if (value <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "$fieldName 값은 양수여야 합니다.")
    }

    private fun Int.toChangeResult(
        operation: String,
        membershipId: Long,
    ): Boolean =
        when (this) {
            0 -> false
            1 -> true
            else -> persistenceError("$operation 작업이 둘 이상의 행에 적용되었습니다. membershipId=$membershipId")
        }

    private fun DataIntegrityViolationException.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) return current.serverErrorMessage?.constraint
            current = current.cause
        }
        return null
    }

    private fun persistenceError(
        message: String,
        cause: Throwable? = null,
    ): Nothing {
        val exception = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
        if (cause != null) exception.initCause(cause)
        throw exception
    }

    private fun safeWriteError(detail: String): MateException = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, detail)

    private companion object {
        const val ACTIVE_ACCOUNT_UNIQUE_CONSTRAINT = "uq_company_memberships_active_account"
    }
}
