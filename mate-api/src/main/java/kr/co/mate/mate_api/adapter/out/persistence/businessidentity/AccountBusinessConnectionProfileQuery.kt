package kr.co.mate.mate_api.adapter.out.persistence.businessidentity

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentRunResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileEnrichmentStepResult
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCompanyProfileRecord
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionCurrentRecord
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPrimaryIndustryRecord
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnection
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionClearReason
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservation
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservationCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativePolicy
import kr.co.mate.mate_api.generated.jooq.tables.Industries
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Component
import java.util.UUID

/** ACTIVE connection과 SIGNUP run·step·NARA 관측을 한 SQL snapshot으로 읽는 callback query다. */
@Component
class AccountBusinessConnectionProfileQuery {
    /** account의 ACTIVE connection과 역사상 유일한 SIGNUP run을 일관된 한 query 결과로 반환한다. */
    fun findCurrent(
        tx: DSLContext,
        accountId: Long,
        connectionId: UUID?,
    ): AccountBusinessConnectionCurrentRecord? {
        var condition: Condition =
            ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID
                .eq(accountId)
                .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
        if (connectionId != null) condition = condition.and(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
        val activeIndustry = INDUSTRIES.`as`("active_nara_industry")
        val records =
            tx
                .select(
                    ACCOUNT_BUSINESS_CONNECTIONS.asterisk(),
                    ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.asterisk(),
                    BUSINESS_IDENTITIES.STATUS,
                    COMPANY_PROFILE_ENRICHMENT_RUNS.asterisk(),
                    COMPANY_PROFILE_ENRICHMENT_STEPS.asterisk(),
                    COMPANY_INDUSTRY_OBSERVATIONS.asterisk(),
                    activeIndustry.ID,
                    activeIndustry.CODE,
                    activeIndustry.NAME,
                ).from(ACCOUNT_BUSINESS_CONNECTIONS)
                .leftJoin(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES)
                .on(ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CONNECTION_ID.eq(ACCOUNT_BUSINESS_CONNECTIONS.ID))
                .join(BUSINESS_IDENTITIES)
                .on(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER))
                .join(COMPANY_PROFILE_ENRICHMENT_RUNS)
                .on(COMPANY_PROFILE_ENRICHMENT_RUNS.ACCOUNT_BUSINESS_CONNECTION_ID.eq(ACCOUNT_BUSINESS_CONNECTIONS.ID))
                .and(COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE.eq(CompanyProfileEnrichmentTriggerType.SIGNUP.name))
                .join(COMPANY_PROFILE_ENRICHMENT_STEPS)
                .on(COMPANY_PROFILE_ENRICHMENT_STEPS.RUN_ID.eq(COMPANY_PROFILE_ENRICHMENT_RUNS.ID))
                .leftJoin(COMPANY_INDUSTRY_OBSERVATIONS)
                .on(COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID.eq(COMPANY_PROFILE_ENRICHMENT_STEPS.ID))
                .leftJoin(activeIndustry)
                .on(activeIndustry.ID.eq(COMPANY_INDUSTRY_OBSERVATIONS.MATCHED_INDUSTRY_ID))
                .and(activeIndustry.IS_ACTIVE.isTrue)
                .and(activeIndustry.DELETED_AT.isNull)
                .where(condition)
                .orderBy(COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE, COMPANY_INDUSTRY_OBSERVATIONS.REGISTRATION_ORDER)
                .limit(MAX_QUERY_ROWS + 1)
                .fetch()
        if (records.isEmpty()) return null
        if (records.size > MAX_QUERY_ROWS) persistenceError("가입 프로필 호환 조회 허용 건수를 초과했습니다.")

        val first = records.first()
        val connection =
            first.into(ACCOUNT_BUSINESS_CONNECTIONS).let { row ->
                AccountBusinessConnection(
                    id = required(row.id, "connection ID가 없습니다."),
                    accountId = required(row.accountId, "connection Account ID가 없습니다."),
                    businessNumber = BusinessNumber(required(row.businessNumber, "connection 사업자번호가 없습니다.").trim()),
                    status = enumValue(row.status, "connection 상태가 올바르지 않습니다."),
                    source = enumValue(row.source, "connection 출처가 올바르지 않습니다."),
                    connectedAt = required(row.connectedAt, "connection 연결시각이 없습니다."),
                    claimedAt = row.claimedAt,
                    clearedAt = row.clearedAt,
                    clearReason =
                        row.clearReason?.let {
                            enumValue<AccountBusinessConnectionClearReason>(
                                it,
                                "connection 해제 사유가 올바르지 않습니다.",
                            )
                        },
                    createdAt = required(row.createdAt, "connection 생성시각이 없습니다."),
                    updatedAt = required(row.updatedAt, "connection 수정시각이 없습니다."),
                )
            }
        val steps =
            records
                .distinctBy { required(it[COMPANY_PROFILE_ENRICHMENT_STEPS.ID], "보강 step ID가 없습니다.") }
                .map { record ->
                    CompanyProfileEnrichmentStepResult(
                        type = enumValue(record[COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE], "보강 step 종류가 올바르지 않습니다."),
                        status = enumValue(record[COMPANY_PROFILE_ENRICHMENT_STEPS.STATUS], "보강 step 상태가 올바르지 않습니다."),
                        attemptCount = required(record[COMPANY_PROFILE_ENRICHMENT_STEPS.ATTEMPT_COUNT], "보강 step 시도 횟수가 없습니다."),
                        nextAttemptAt = record[COMPANY_PROFILE_ENRICHMENT_STEPS.NEXT_ATTEMPT_AT],
                        completedAt = record[COMPANY_PROFILE_ENRICHMENT_STEPS.COMPLETED_AT],
                    )
                }.sortedBy { CompanyProfileEnrichmentPolicy.STEP_ORDER.indexOf(it.type) }
        runCatching { CompanyProfileEnrichmentPolicy.requireCompleteStepSet(steps.map(CompanyProfileEnrichmentStepResult::type)) }
            .getOrElse { persistenceError("가입 프로필 보강 step 집합이 올바르지 않습니다.") }
        val enrichmentRun = toRunResult(first, steps)
        val observations = records.mapNotNull(::toObservation)
        val primary = selectedPrimary(records, observations, activeIndustry)
        val naraStatus = steps.single { it.type == CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES }.status
        return AccountBusinessConnectionCurrentRecord(
            connection = connection,
            identityStatus = enumValue(first[BUSINESS_IDENTITIES.STATUS], "사업자 identity 상태가 올바르지 않습니다."),
            enrichmentStatus = legacyStatus(naraStatus),
            companyProfile = first.toCompanyProfile(),
            primaryIndustry = primary,
            reportSnapshotId =
                records
                    .firstOrNull {
                        it[COMPANY_PROFILE_ENRICHMENT_STEPS.STEP_TYPE] == CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT.name
                    }?.get(COMPANY_PROFILE_ENRICHMENT_STEPS.REPORT_SNAPSHOT_ID),
            enrichmentRun = enrichmentRun,
            businessStatus = first[COMPANY_PROFILE_ENRICHMENT_RUNS.NTS_BUSINESS_STATUS]?.let(NtsBusinessStatus::valueOf),
        )
    }

    private fun Record.toCompanyProfile(): AccountBusinessConnectionCompanyProfileRecord? {
        this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.CONNECTION_ID] ?: return null
        return AccountBusinessConnectionCompanyProfileRecord(
            lookupStatus =
                enumValue(
                    this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.LOOKUP_STATUS],
                    "가입 회사 기본정보 조회 상태가 올바르지 않습니다.",
                ),
            companyName = this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.COMPANY_NAME],
            representativeName = this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.REPRESENTATIVE_NAME],
            baseAddress = this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.BASE_ADDRESS],
            detailAddress = this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.DETAIL_ADDRESS],
            telephoneNumber = this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.TELEPHONE_NUMBER],
            observedAt =
                required(
                    this[ACCOUNT_BUSINESS_CONNECTION_COMPANY_PROFILES.OBSERVED_AT],
                    "가입 회사 기본정보 확인 시각이 없습니다.",
                ),
        )
    }

    private fun toRunResult(
        record: Record,
        steps: List<CompanyProfileEnrichmentStepResult>,
    ) = CompanyProfileEnrichmentRunResult(
        id = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.ID], "보강 run ID가 없습니다."),
        triggerType = enumValue(record[COMPANY_PROFILE_ENRICHMENT_RUNS.TRIGGER_TYPE], "보강 trigger가 올바르지 않습니다."),
        status = enumValue(record[COMPANY_PROFILE_ENRICHMENT_RUNS.STATUS], "보강 run 상태가 올바르지 않습니다."),
        totalSteps = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.TOTAL_STEPS], "보강 전체 step 수가 없습니다."),
        completedSteps = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_STEPS], "보강 완료 step 수가 없습니다."),
        steps = steps,
        startedAt = record[COMPANY_PROFILE_ENRICHMENT_RUNS.STARTED_AT],
        completedAt = record[COMPANY_PROFILE_ENRICHMENT_RUNS.COMPLETED_AT],
        createdAt = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.CREATED_AT], "보강 run 생성시각이 없습니다."),
        updatedAt = required(record[COMPANY_PROFILE_ENRICHMENT_RUNS.UPDATED_AT], "보강 run 수정시각이 없습니다."),
    )

    private fun toObservation(record: Record): CompanyIndustryObservation? {
        val id = record[COMPANY_INDUSTRY_OBSERVATIONS.ID] ?: return null
        return CompanyIndustryObservation(
            id = id,
            runId = required(record[COMPANY_INDUSTRY_OBSERVATIONS.RUN_ID], "NARA 관측 run ID가 없습니다."),
            stepId = required(record[COMPANY_INDUSTRY_OBSERVATIONS.STEP_ID], "NARA 관측 step ID가 없습니다."),
            candidate =
                CompanyIndustryObservationCandidate(
                    registrationOrder = required(record[COMPANY_INDUSTRY_OBSERVATIONS.REGISTRATION_ORDER], "NARA 관측 순서가 없습니다."),
                    rawCode = required(record[COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_CODE], "NARA 관측 code가 없습니다."),
                    rawName = record[COMPANY_INDUSTRY_OBSERVATIONS.RAW_INDUSTRY_NAME],
                    representative = required(record[COMPANY_INDUSTRY_OBSERVATIONS.REPRESENTATIVE], "NARA 대표 여부가 없습니다."),
                    normalizedSourceName = record[COMPANY_INDUSTRY_OBSERVATIONS.NORMALIZED_SOURCE_NAME],
                    resolutionStatus = enumValue(record[COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_STATUS], "NARA 해석 상태가 올바르지 않습니다."),
                    resolutionKind =
                        record[COMPANY_INDUSTRY_OBSERVATIONS.RESOLUTION_KIND]?.let {
                            enumValue<IndustryReferenceMatchMethod>(
                                it,
                                "NARA 해석 종류가 올바르지 않습니다.",
                            )
                        },
                    matchedIndustryId = record[COMPANY_INDUSTRY_OBSERVATIONS.MATCHED_INDUSTRY_ID],
                    mappingId = record[COMPANY_INDUSTRY_OBSERVATIONS.INDUSTRY_REFERENCE_MAPPING_ID],
                ),
            observedAt = required(record[COMPANY_INDUSTRY_OBSERVATIONS.OBSERVED_AT], "NARA 관측시각이 없습니다."),
        )
    }

    private fun selectedPrimary(
        records: List<Record>,
        observations: List<CompanyIndustryObservation>,
        activeIndustry: Industries,
    ): AccountBusinessConnectionPrimaryIndustryRecord? {
        val selected = CompanyIndustryRepresentativePolicy.derive(observations).sourceObservation ?: return null
        val record = records.singleOrNull { it[COMPANY_INDUSTRY_OBSERVATIONS.ID] == selected.id } ?: return null
        val industryId = record[activeIndustry.ID] ?: return null
        return AccountBusinessConnectionPrimaryIndustryRecord(
            industryId = industryId,
            code = required(record[activeIndustry.CODE], "현재 대표 업종 code가 없습니다."),
            name = required(record[activeIndustry.NAME], "현재 대표 업종 이름이 없습니다."),
            enrichedAt = selected.observedAt,
        )
    }

    private fun legacyStatus(status: CompanyProfileEnrichmentStepStatus): AccountBusinessConnectionEnrichmentStatus =
        when (status) {
            CompanyProfileEnrichmentStepStatus.PENDING -> AccountBusinessConnectionEnrichmentStatus.PENDING
            CompanyProfileEnrichmentStepStatus.PROCESSING -> AccountBusinessConnectionEnrichmentStatus.PROCESSING
            CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE -> AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT
            CompanyProfileEnrichmentStepStatus.SUCCESS,
            CompanyProfileEnrichmentStepStatus.NO_DATA,
            -> AccountBusinessConnectionEnrichmentStatus.SUCCEEDED
            CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
            CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
            -> AccountBusinessConnectionEnrichmentStatus.FAILED
            CompanyProfileEnrichmentStepStatus.CANCELLED -> AccountBusinessConnectionEnrichmentStatus.CANCELLED
        }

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
        const val MAX_QUERY_ROWS = 2002
    }
}
