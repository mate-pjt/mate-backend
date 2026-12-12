package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryObservationReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryObservationWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertCompanyIndustryObservationsCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentRunStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservation
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservationCandidate
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.util.UUID

/** ordered NARA 관측의 append와 terminal-success read만 담당하는 jOOQ adapter다. */
@Repository
class CompanyIndustryObservationPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyIndustryObservationWritePort,
    CompanyIndustryObservationReadPort {
    override fun insertAll(command: InsertCompanyIndustryObservationsCommand): List<CompanyIndustryObservation> =
        command.observations.map { candidate ->
            val id =
                dsl
                    .insertInto(COMPANY_INDUSTRY_OBSERVATIONS)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.RUN_ID, command.runId)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID, command.stepId)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.REGISTRATION_ORDER, candidate.registrationOrder)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_CODE, candidate.rawCode)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_NAME, candidate.rawName)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.REPRESENTATIVE, candidate.representative)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.NORMALIZED_SOURCE_NAME, candidate.normalizedSourceName)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_STATUS, candidate.resolutionStatus.name)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_KIND, candidate.resolutionKind?.name)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.MATCHED_INDUSTRY_ID, candidate.matchedIndustryId)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.INDUSTRY_REFERENCE_MAPPING_ID, candidate.mappingId)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.OBSERVED_AT, command.observedAt)
                    .set(COMPANY_INDUSTRY_OBSERVATIONS.CREATED_AT, command.createdAt)
                    .returning(COMPANY_INDUSTRY_OBSERVATIONS.ID)
                    .fetchOne(COMPANY_INDUSTRY_OBSERVATIONS.ID)
                    ?: persistenceError("회사 업종 관측 ID가 없습니다.")
            CompanyIndustryObservation(id, command.runId, command.stepId, candidate, command.observedAt)
        }

    override fun findSuccessfulRun(runId: UUID): List<CompanyIndustryObservation> = findSuccessfulRun(dsl, runId)

    /** 상위 jOOQ callback transaction에서 완료된 SIGNUP NARA 관측을 읽는다. */
    fun findSuccessfulRun(
        tx: DSLContext,
        runId: UUID,
    ): List<CompanyIndustryObservation> =
        observationSelect(tx)
            .join(COMPANY_PROFILE_ENRICHMENT_STEPS)
            .on(COMPANY_PROFILE_ENRICHMENT_STEPS.ID.eq(COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID))
            .join(COMPANY_PROFILE_ENRICHMENT_RUNS)
            .on(COMPANY_PROFILE_ENRICHMENT_RUNS.ID.eq(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID))
            .where(COMPANY_INDUSTRY_OBSERVATIONS.RUN_ID.eq(runId))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(runId))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE.eq(CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES.name))
            .and(COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS.eq(CompanyProfileEnrichmentStepStatus.SUCCESS.name))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq(CompanyProfileEnrichmentTriggerType.SIGNUP.name))
            .and(COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS.eq(CompanyProfileEnrichmentRunStatus.COMPLETED.name))
            .orderBy(COMPANY_INDUSTRY_OBSERVATIONS.REGISTRATION_ORDER)
            .limit(MAX_OBSERVATIONS + 1)
            .fetch(::toObservation)
            .also { if (it.size > MAX_OBSERVATIONS) persistenceError("회사 업종 관측 허용 건수를 초과했습니다.") }

    private fun observationSelect(tx: DSLContext) =
        tx
            .select(
                COMPANY_INDUSTRY_OBSERVATIONS.ID,
                COMPANY_INDUSTRY_OBSERVATIONS.RUN_ID,
                COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID,
                COMPANY_INDUSTRY_OBSERVATIONS.REGISTRATION_ORDER,
                COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_CODE,
                COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_NAME,
                COMPANY_INDUSTRY_OBSERVATIONS.REPRESENTATIVE,
                COMPANY_INDUSTRY_OBSERVATIONS.NORMALIZED_SOURCE_NAME,
                COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_STATUS,
                COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_KIND,
                COMPANY_INDUSTRY_OBSERVATIONS.MATCHED_INDUSTRY_ID,
                COMPANY_INDUSTRY_OBSERVATIONS.INDUSTRY_REFERENCE_MAPPING_ID,
                COMPANY_INDUSTRY_OBSERVATIONS.OBSERVED_AT,
            ).from(COMPANY_INDUSTRY_OBSERVATIONS)

    private fun toObservation(record: Record): CompanyIndustryObservation =
        CompanyIndustryObservation(
            id = required(record[COMPANY_INDUSTRY_OBSERVATIONS.ID], "회사 업종 관측 ID가 없습니다."),
            runId = required(record[COMPANY_INDUSTRY_OBSERVATIONS.RUN_ID], "회사 업종 관측 run ID가 없습니다."),
            stepId = required(record[COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID], "회사 업종 관측 step ID가 없습니다."),
            candidate =
                CompanyIndustryObservationCandidate(
                    registrationOrder =
                        required(record[COMPANY_INDUSTRY_OBSERVATIONS.REGISTRATION_ORDER], "회사 업종 관측 순서가 없습니다."),
                    rawCode = required(record[COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_CODE], "회사 업종 관측 code가 없습니다."),
                    rawName = record[COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_NAME],
                    representative =
                        required(record[COMPANY_INDUSTRY_OBSERVATIONS.REPRESENTATIVE], "회사 업종 대표 여부가 없습니다."),
                    normalizedSourceName = record[COMPANY_INDUSTRY_OBSERVATIONS.NORMALIZED_SOURCE_NAME],
                    resolutionStatus =
                        enumValue(record[COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_STATUS], "회사 업종 해석 상태가 올바르지 않습니다."),
                    resolutionKind =
                        record[COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_KIND]?.let {
                            enumValue<IndustryReferenceMatchMethod>(it, "회사 업종 해석 종류가 올바르지 않습니다.")
                        },
                    matchedIndustryId = record[COMPANY_INDUSTRY_OBSERVATIONS.MATCHED_INDUSTRY_ID],
                    mappingId = record[COMPANY_INDUSTRY_OBSERVATIONS.INDUSTRY_REFERENCE_MAPPING_ID],
                ),
            observedAt = required(record[COMPANY_INDUSTRY_OBSERVATIONS.OBSERVED_AT], "회사 업종 관측 시각이 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val MAX_OBSERVATIONS = 2000
    }
}
