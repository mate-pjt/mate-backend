package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.ActiveCompanyPositionNameConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyPositionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** Company-scoped position 조회를 membership mutation과 분리한다. */
@Repository
class CompanyPositionPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyPositionPort {
    override fun existsActiveCompany(companyId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull),
        )

    override fun findAllActive(companyId: Long): List<CompanyPositionRecord> =
        dsl
            .selectFrom(COMPANY_POSITIONS)
            .where(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
            .and(COMPANY_POSITIONS.DELETED_AT.isNull)
            .orderBy(
                COMPANY_POSITIONS.TYPE.desc(),
                COMPANY_POSITIONS.NAME.asc(),
                COMPANY_POSITIONS.ID.asc(),
            ).fetch()
            .map { it.toRecord() }

    override fun findActiveById(
        companyId: Long,
        positionId: Long,
    ): CompanyPositionRecord? =
        dsl
            .selectFrom(COMPANY_POSITIONS)
            .where(COMPANY_POSITIONS.ID.eq(positionId))
            .and(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
            .and(COMPANY_POSITIONS.DELETED_AT.isNull)
            .fetchOne()
            ?.toRecord()

    override fun findRepresentative(companyId: Long): CompanyPositionRecord? =
        dsl
            .selectFrom(COMPANY_POSITIONS)
            .where(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
            .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.REPRESENTATIVE.name))
            .and(COMPANY_POSITIONS.DELETED_AT.isNull)
            .fetchOne()
            ?.toRecord()

    override fun findActiveCustomByName(
        companyId: Long,
        name: String,
    ): CompanyPositionRecord? =
        dsl
            .selectFrom(COMPANY_POSITIONS)
            .where(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
            .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.CUSTOM.name))
            .and(COMPANY_POSITIONS.NAME.eq(name))
            .and(COMPANY_POSITIONS.DELETED_AT.isNull)
            .fetchOne()
            ?.toRecord()

    override fun insertCustom(
        companyId: Long,
        name: String,
        createdAt: OffsetDateTime,
    ): CompanyPositionRecord =
        try {
            dsl
                .insertInto(COMPANY_POSITIONS)
                .set(COMPANY_POSITIONS.COMPANY_ID, companyId)
                .set(COMPANY_POSITIONS.TYPE, CompanyPositionType.CUSTOM.name)
                .set(COMPANY_POSITIONS.NAME, name)
                .set(COMPANY_POSITIONS.VERSION, 1L)
                .set(COMPANY_POSITIONS.CREATED_AT, createdAt)
                .set(COMPANY_POSITIONS.UPDATED_AT, createdAt)
                .returning()
                .fetchOne()
                ?.toRecord() ?: error("회사 직급 저장 결과를 반환받지 못했습니다.")
        } catch (exception: DataIntegrityViolationException) {
            if (exception.postgresConstraintName() == ACTIVE_NAME_UNIQUE_CONSTRAINT) {
                throw ActiveCompanyPositionNameConflictException(exception)
            }
            throw safeWriteError("회사 직급 저장에 실패했습니다. companyId=$companyId")
        } catch (_: DataAccessException) {
            throw safeWriteError("회사 직급 저장에 실패했습니다. companyId=$companyId")
        }

    override fun renameCustom(
        companyId: Long,
        positionId: Long,
        expectedVersion: Long,
        name: String,
        updatedAt: OffsetDateTime,
    ): Boolean =
        try {
            dsl
                .update(COMPANY_POSITIONS)
                .set(COMPANY_POSITIONS.NAME, name)
                .set(COMPANY_POSITIONS.VERSION, COMPANY_POSITIONS.VERSION.plus(1L))
                .set(COMPANY_POSITIONS.UPDATED_AT, updatedAt)
                .where(COMPANY_POSITIONS.ID.eq(positionId))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
                .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.CUSTOM.name))
                .and(COMPANY_POSITIONS.VERSION.eq(expectedVersion))
                .and(COMPANY_POSITIONS.DELETED_AT.isNull)
                .execute() == 1
        } catch (exception: DataIntegrityViolationException) {
            if (exception.postgresConstraintName() == ACTIVE_NAME_UNIQUE_CONSTRAINT) {
                throw ActiveCompanyPositionNameConflictException(exception)
            }
            throw safeWriteError("회사 직급 이름 변경에 실패했습니다. companyId=$companyId, positionId=$positionId")
        } catch (_: DataAccessException) {
            throw safeWriteError("회사 직급 이름 변경에 실패했습니다. companyId=$companyId, positionId=$positionId")
        }

    override fun countActiveMembershipReferences(
        companyId: Long,
        positionId: Long,
    ): Int =
        dsl.fetchCount(
            COMPANY_MEMBERSHIPS,
            COMPANY_MEMBERSHIPS.COMPANY_ID
                .eq(companyId)
                .and(COMPANY_MEMBERSHIPS.POSITION_ID.eq(positionId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name)),
        )

    override fun softDeleteCustom(
        companyId: Long,
        positionId: Long,
        expectedVersion: Long,
        deletedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(COMPANY_POSITIONS)
            .set(COMPANY_POSITIONS.VERSION, COMPANY_POSITIONS.VERSION.plus(1L))
            .set(COMPANY_POSITIONS.UPDATED_AT, deletedAt)
            .set(COMPANY_POSITIONS.DELETED_AT, deletedAt)
            .where(COMPANY_POSITIONS.ID.eq(positionId))
            .and(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
            .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.CUSTOM.name))
            .and(COMPANY_POSITIONS.VERSION.eq(expectedVersion))
            .and(COMPANY_POSITIONS.DELETED_AT.isNull)
            .execute() == 1

    private fun CompanyPositionsRecord.toRecord(): CompanyPositionRecord =
        CompanyPositionRecord(
            id = requireNotNull(id),
            companyId = requireNotNull(companyId),
            type = CompanyPositionType.valueOf(requireNotNull(type)),
            name = requireNotNull(name),
            version = requireNotNull(version),
            createdAt = requireNotNull(createdAt),
            updatedAt = requireNotNull(updatedAt),
            deletedAt = deletedAt,
        )

    private fun DataIntegrityViolationException.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) return current.serverErrorMessage?.constraint
            current = current.cause
        }
        return null
    }

    private fun safeWriteError(detail: String): MateException = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, detail)

    private companion object {
        const val ACTIVE_NAME_UNIQUE_CONSTRAINT = "uq_company_positions_active_name"
    }
}
