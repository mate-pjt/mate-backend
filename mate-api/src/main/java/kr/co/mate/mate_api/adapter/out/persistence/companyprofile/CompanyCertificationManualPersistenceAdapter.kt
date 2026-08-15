package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationManualPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationManualStoredValue
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCertificationManualPersistenceCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyCertificationManualCurrent
import kr.co.mate.mate_api.domain.companyprofile.CompanyCertificationManualPlan
import kr.co.mate.mate_api.domain.companyprofile.CompanyCertificationManualPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.exception.DataAccessException
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** certification stable aggregate를 잠그고 tri-state policy 결과와 typed history를 원자 저장한다. */
@Repository
class CompanyCertificationManualPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyCertificationManualPersistencePort {
    override fun update(command: UpdateCompanyCertificationManualPersistenceCommand): CompanyCertificationManualStoredValue =
        mapKnownConstraints {
            lockCompany(command.companyId)
            val current = lockCurrent(command)
            when (val plan = CompanyCertificationManualPolicy.plan(current, command.expectedVersion, command.status)) {
                is CompanyCertificationManualPlan.Insert -> insert(command, plan.status)
                is CompanyCertificationManualPlan.Reactivate -> reactivate(command, required(current), plan.status, plan.version)
                is CompanyCertificationManualPlan.Update -> applyUpdate(command, required(current), plan.status, plan.version)
                CompanyCertificationManualPlan.NoOp -> required(current).toStored(command)
                CompanyCertificationManualPlan.VersionConflict -> fail(CompanyProfileManualErrorCode.CERTIFICATION_VERSION_CONFLICT)
            }
        }

    private fun insert(
        command: UpdateCompanyCertificationManualPersistenceCommand,
        status: CompanyProfileCertificationStatus,
    ): CompanyCertificationManualStoredValue {
        val id = UUID.randomUUID()
        dsl
            .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID, id)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID, command.companyId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE, command.type.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS, status.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE, CompanyProfileValueSource.ADMIN_MANUAL.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION, 1L)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE, true)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_BY_ACCOUNT_ID, command.accountId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT, command.now)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CREATED_AT, command.now)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.UPDATED_AT, command.now)
            .execute()
        appendHistory(command, id, "ADD", null, status, 1L)
        return CompanyCertificationManualStoredValue(command.type, status, 1L, command.now)
    }

    private fun reactivate(
        command: UpdateCompanyCertificationManualPersistenceCommand,
        current: CompanyCertificationManualCurrent,
        status: CompanyProfileCertificationStatus,
        version: Long,
    ): CompanyCertificationManualStoredValue {
        closeOpen(current.id, command.now)
        updateCurrent(command, current.id, status, version, true)
        appendHistory(command, current.id, "ADD", null, status, version)
        return CompanyCertificationManualStoredValue(command.type, status, version, command.now)
    }

    private fun applyUpdate(
        command: UpdateCompanyCertificationManualPersistenceCommand,
        current: CompanyCertificationManualCurrent,
        status: CompanyProfileCertificationStatus,
        version: Long,
    ): CompanyCertificationManualStoredValue {
        closeOpen(current.id, command.now)
        updateCurrent(command, current.id, status, version, true)
        appendHistory(command, current.id, "UPDATE", current.status, status, version)
        return CompanyCertificationManualStoredValue(command.type, status, version, command.now)
    }

    private fun updateCurrent(
        command: UpdateCompanyCertificationManualPersistenceCommand,
        id: UUID,
        status: CompanyProfileCertificationStatus,
        version: Long,
        active: Boolean,
    ) {
        val updated =
            dsl
                .update(COMPANY_PUBLIC_CERTIFICATION_VALUES)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS, status.name)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE, CompanyProfileValueSource.ADMIN_MANUAL.name)
                .setNull(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_ID)
                .setNull(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_OBSERVATION_ID)
                .setNull(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_DATE)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION, version)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE, active)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_BY_ACCOUNT_ID, command.accountId)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT, command.now)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.DEACTIVATED_AT, if (active) null else command.now)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.UPDATED_AT, command.now)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID.eq(id))
                .execute()
        if (updated != 1) persistenceError()
    }

    private fun closeOpen(
        id: UUID,
        now: OffsetDateTime,
    ) {
        val count =
            dsl
                .update(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_TO, now)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID.eq(id))
                .and(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_TO.isNull)
                .execute()
        if (count != 1) persistenceError()
    }

    @Suppress("LongParameterList")
    private fun appendHistory(
        command: UpdateCompanyCertificationManualPersistenceCommand,
        id: UUID,
        action: String,
        before: CompanyProfileCertificationStatus?,
        after: CompanyProfileCertificationStatus?,
        version: Long,
    ) {
        dsl
            .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID, id)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.COMPANY_ID, command.companyId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_TYPE, command.type.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ACTION, action)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.BEFORE_STATUS, before?.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.AFTER_STATUS, after?.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.RESULTING_VERSION, version)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALUE_SOURCE, CompanyProfileValueSource.ADMIN_MANUAL.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CONFIRMED_BY_ACCOUNT_ID, command.accountId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_FROM, command.now)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CREATED_AT, command.now)
            .execute()
    }

    private fun lockCompany(companyId: Long) {
        val found =
            dsl
                .select(COMPANIES.ID)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
        if (found == null) fail(CompanyErrorCode.COMPANY_NOT_FOUND)
    }

    private fun lockCurrent(command: UpdateCompanyCertificationManualPersistenceCommand): CompanyCertificationManualCurrent? =
        dsl
            .selectFrom(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(command.companyId))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE.eq(command.type.name))
            .forUpdate()
            .fetchOne()
            ?.let(::toCurrent)

    private fun toCurrent(record: Record): CompanyCertificationManualCurrent =
        CompanyCertificationManualCurrent(
            required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.ID]),
            enumValue(required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS])),
            enumValue(required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE])),
            required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION]),
            required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE]),
            required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT]),
        )

    private fun CompanyCertificationManualCurrent.toStored(command: UpdateCompanyCertificationManualPersistenceCommand) =
        CompanyCertificationManualStoredValue(command.type, status, version, confirmedAt)

    private inline fun <T> mapKnownConstraints(block: () -> T): T =
        try {
            block()
        } catch (exception: DataIntegrityViolationException) {
            throwMapped(exception)
        } catch (exception: DataAccessException) {
            throwMapped(exception)
        }

    private fun throwMapped(exception: RuntimeException): Nothing =
        when (exception.postgresConstraintName()) {
            "uq_certification_value_identity", "uq_certification_history_open_version", "uq_certification_history_version" ->
                fail(CompanyProfileManualErrorCode.CERTIFICATION_VERSION_CONFLICT)
            else -> throw exception
        }

    private fun Throwable.postgresConstraintName(): String? =
        generateSequence(this as Throwable?) { it.cause }
            .filterIsInstance<PSQLException>()
            .firstOrNull()
            ?.serverErrorMessage
            ?.constraint

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "certification 수기 저장 상태가 올바르지 않습니다.")

    private fun fail(errorCode: kr.co.mate.mate_api.global.exception.ErrorCode): Nothing = throw MateException(errorCode)
}
