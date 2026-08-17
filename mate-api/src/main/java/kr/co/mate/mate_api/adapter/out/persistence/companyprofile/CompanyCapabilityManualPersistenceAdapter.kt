package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityManualPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityManualStoredValue
import kr.co.mate.mate_api.application.port.out.companyprofile.CreateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.DeleteCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityCreatePlan
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityDeletePlan
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualCurrent
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityUpdatePlan
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.exception.DataAccessException
import org.postgresql.util.PSQLException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.util.UUID

/** capability stable aggregate를 잠그고 순수 policy 결과에 따라 current와 history를 저장한다. */
@Repository
class CompanyCapabilityManualPersistenceAdapter(
    private val dsl: DSLContext,
    private val stateStore: CompanyCapabilityManualStateStore,
    private val historyWriter: CompanyCapabilityManualHistoryWriter,
) : CompanyCapabilityManualPersistencePort {
    override fun create(command: CreateCompanyCapabilityManualPersistenceCommand): CompanyCapabilityManualStoredValue =
        mapKnownConstraints {
            stateStore.lockCompany(command.companyId)
            stateStore.lockIndustry(command.industryId)
            val current = stateStore.lockByIdentity(command.companyId, command.industryId, command.input.normalizedSubjectName)
            when (val plan = CompanyCapabilityManualPolicy.planCreate(current, command.input)) {
                is CompanyCapabilityCreatePlan.Insert -> insert(command)
                is CompanyCapabilityCreatePlan.Reactivate -> reactivate(command, required(current), plan.version)
                CompanyCapabilityCreatePlan.Duplicate -> fail(CompanyProfileManualErrorCode.CAPABILITY_DUPLICATE)
            }
        }

    override fun update(command: UpdateCompanyCapabilityManualPersistenceCommand): CompanyCapabilityManualStoredValue =
        mapKnownConstraints {
            stateStore.lockCompany(command.companyId)
            val current =
                stateStore.lockById(command.companyId, command.assessmentId) ?: fail(CompanyProfileManualErrorCode.CAPABILITY_NOT_FOUND)
            when (val plan = CompanyCapabilityManualPolicy.planUpdate(current, command.expectedVersion, command.values)) {
                CompanyCapabilityUpdatePlan.NoOp -> current.toStored()
                CompanyCapabilityUpdatePlan.NotFound -> fail(CompanyProfileManualErrorCode.CAPABILITY_NOT_FOUND)
                CompanyCapabilityUpdatePlan.VersionConflict -> fail(CompanyProfileManualErrorCode.CAPABILITY_VERSION_CONFLICT)
                is CompanyCapabilityUpdatePlan.Update -> applyUpdate(command, current, plan.version)
            }
        }

    override fun delete(command: DeleteCompanyCapabilityManualPersistenceCommand) {
        mapKnownConstraints {
            stateStore.lockCompany(command.companyId)
            val current = stateStore.lockById(command.companyId, command.assessmentId)
            when (val plan = CompanyCapabilityManualPolicy.planDelete(current)) {
                CompanyCapabilityDeletePlan.NotFound -> fail(CompanyProfileManualErrorCode.CAPABILITY_NOT_FOUND)
                is CompanyCapabilityDeletePlan.Remove -> applyDelete(command, required(current), plan.version)
            }
        }
    }

    private fun insert(command: CreateCompanyCapabilityManualPersistenceCommand): CompanyCapabilityManualStoredValue {
        val id = UUID.randomUUID()
        val values = command.input.values
        dsl
            .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID, id)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID, command.companyId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID, command.industryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME, command.input.normalizedSubjectName)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME, command.input.subjectName)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW, values.amountKrw.toBigIntegerExact())
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR, values.assessmentYear?.toShort())
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE, values.representativeLicense)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE, CompanyProfileValueSource.ADMIN_MANUAL.name)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION, 1L)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE, true)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_BY_ACCOUNT_ID, command.accountId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_AT, command.now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CREATED_AT, command.now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.UPDATED_AT, command.now)
            .execute()
        historyWriter.appendInitial(
            dsl,
            id,
            command.companyId,
            command.industryId,
            command.input.normalizedSubjectName,
            values,
            command.accountId,
            command.now,
        )
        return CompanyCapabilityManualStoredValue(
            id,
            1L,
            command.input.subjectName,
            values.amountKrw,
            values.assessmentYear,
            values.representativeLicense,
            command.now,
        )
    }

    private fun reactivate(
        command: CreateCompanyCapabilityManualPersistenceCommand,
        current: CompanyCapabilityManualCurrent,
        version: Long,
    ): CompanyCapabilityManualStoredValue {
        val values = command.input.values
        stateStore.updateManualCurrent(current, values, version, command.accountId, command.now, true)
        historyWriter.appendReactivation(dsl, current, command.companyId, values, command.accountId, version, command.now)
        return CompanyCapabilityManualStoredValue(
            current.id,
            version,
            current.subjectName,
            values.amountKrw,
            values.assessmentYear,
            values.representativeLicense,
            command.now,
        )
    }

    private fun applyUpdate(
        command: UpdateCompanyCapabilityManualPersistenceCommand,
        current: CompanyCapabilityManualCurrent,
        version: Long,
    ): CompanyCapabilityManualStoredValue {
        stateStore.updateManualCurrent(
            current,
            command.values,
            version,
            command.accountId,
            command.now,
            true,
        )
        historyWriter.appendUpdate(dsl, current, command.companyId, command.values, command.accountId, version, command.now)
        return CompanyCapabilityManualStoredValue(
            current.id,
            version,
            current.subjectName,
            command.values.amountKrw,
            command.values.assessmentYear,
            command.values.representativeLicense,
            command.now,
        )
    }

    private fun applyDelete(
        command: DeleteCompanyCapabilityManualPersistenceCommand,
        current: CompanyCapabilityManualCurrent,
        version: Long,
    ) {
        stateStore.updateManualCurrent(
            current,
            kr.co.mate.mate_api.domain.companyprofile
                .CompanyCapabilityManualValues(current.amountKrw, current.assessmentYear, current.representativeLicense),
            version,
            command.accountId,
            command.now,
            false,
        )
        historyWriter.appendRemove(dsl, current, command.companyId, command.accountId, version, command.now)
    }

    private fun CompanyCapabilityManualCurrent.toStored(): CompanyCapabilityManualStoredValue =
        CompanyCapabilityManualStoredValue(id, version, subjectName, amountKrw, assessmentYear, representativeLicense, confirmedAt)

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
            "uq_capability_entry_identity" -> fail(CompanyProfileManualErrorCode.CAPABILITY_DUPLICATE)
            "uq_capability_history_open_version", "uq_capability_history_version" ->
                fail(CompanyProfileManualErrorCode.CAPABILITY_VERSION_CONFLICT)
            else -> throw exception
        }

    private fun Throwable.postgresConstraintName(): String? =
        generateSequence(this as Throwable?) { it.cause }
            .filterIsInstance<PSQLException>()
            .firstOrNull()
            ?.serverErrorMessage
            ?.constraint

    private fun <T : Any> required(value: T?): T =
        value ?: throw MateException(kr.co.mate.mate_api.global.exception.GlobalErrorCode.INTERNAL_SERVER_ERROR)

    private fun fail(errorCode: kr.co.mate.mate_api.global.exception.ErrorCode): Nothing = throw MateException(errorCode)
}
