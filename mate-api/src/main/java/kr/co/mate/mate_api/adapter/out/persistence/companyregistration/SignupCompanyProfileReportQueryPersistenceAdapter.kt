package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPermissionSql
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyCertificationReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupCompanyProfileReportReadModel
import kr.co.mate.mate_api.application.port.out.companyregistration.SignupRegisteredIndustryReadModel
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyCapabilityCandidate
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyCapabilitySummaryPolicy
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_ENRICHMENT_STEPS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import java.util.UUID

/** 같은 사업자번호의 G2B 보고서 관측만 읽어 가입 화면의 단일 시공능력·인증 요약으로 만든다. */
@Repository
class SignupCompanyProfileReportQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : SignupCompanyProfileReportQueryPort {
    private val connections = ACCOUNT_BUSINESS_CONNECTIONS
    private val runs = COMPANY_PROFILE_ENRICHMENT_RUNS
    private val steps = COMPANY_PROFILE_ENRICHMENT_STEPS

    /** 다른 회사·회원의 가입 조회나 진행 중인 결과는 등록 제안에 섞지 않는다. */
    private fun completedSignup(
        accountId: Long,
        businessNumber: BusinessNumber,
    ): Condition =
        connections.ACCOUNT_ID
            .eq(accountId)
            .and(connections.BUSINESS_NUMBER.eq(businessNumber.value))
            .and(connections.STATUS.eq("ACTIVE"))
            .and(runs.BUSINESS_NUMBER.eq(businessNumber.value))
            .and(runs.REQUESTED_BY_ACCOUNT_ID.eq(accountId))
            .and(runs.TRIGGER_TYPE.eq("SIGNUP"))
            .and(runs.STATUS.eq("COMPLETED"))

    override fun hasFailedPerformanceLookup(
        accountId: Long,
        businessNumber: BusinessNumber,
    ): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(connections)
                .join(runs)
                .on(runs.ACCOUNT_BUSINESS_CONNECTION_ID.eq(connections.ID))
                .join(steps)
                .on(steps.RUN_ID.eq(runs.ID))
                .where(completedSignup(accountId, businessNumber))
                .and(steps.STEP_TYPE.`in`("G2B_CAPABILITY_REPORT", "PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE"))
                .and(steps.STATUS.`in`("PERMANENT_FAILURE", "IDENTITY_MISMATCH")),
        )

    override fun findRegisteredIndustries(
        accountId: Long,
        businessNumber: BusinessNumber,
    ): List<SignupRegisteredIndustryReadModel> {
        val observations = COMPANY_INDUSTRY_OBSERVATIONS
        return dsl
            .selectDistinct(INDUSTRIES.ID, INDUSTRIES.CODE, INDUSTRIES.NAME)
            .from(connections)
            .join(runs)
            .on(runs.ACCOUNT_BUSINESS_CONNECTION_ID.eq(connections.ID))
            .join(steps)
            .on(steps.RUN_ID.eq(runs.ID))
            .join(observations)
            .on(observations.STEP_ID.eq(steps.ID))
            .and(observations.RUN_ID.eq(runs.ID))
            .join(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(observations.MATCHED_INDUSTRY_ID))
            .where(completedSignup(accountId, businessNumber))
            .and(steps.STEP_TYPE.eq("NARA_REGISTERED_INDUSTRIES"))
            .and(steps.STATUS.eq("SUCCESS"))
            .and(INDUSTRIES.CODE.isNotNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .orderBy(INDUSTRIES.CODE)
            .fetch {
                SignupRegisteredIndustryReadModel(
                    requireNotNull(it[INDUSTRIES.ID]),
                    requireNotNull(it[INDUSTRIES.CODE]),
                    requireNotNull(it[INDUSTRIES.NAME]),
                )
            }
    }

    /** 가입 조회가 끝난 뒤에는 회사에 반영된 마지막 나라장터 관측과 실제 보유 목록의 교집합을 사용한다. */
    override fun findCurrentCompanyIndustries(
        accountId: Long,
        companyId: Long,
        businessNumber: BusinessNumber,
    ): List<SignupRegisteredIndustryReadModel> {
        val state = COMPANY_INDUSTRY_PROJECTION_STATES
        val runs = COMPANY_PROFILE_ENRICHMENT_RUNS
        val observations = COMPANY_INDUSTRY_OBSERVATIONS
        val held = COMPANY_INDUSTRIES
        return dsl
            .selectDistinct(INDUSTRIES.ID, INDUSTRIES.CODE, INDUSTRIES.NAME)
            .from(COMPANIES)
            .join(state)
            .on(state.COMPANY_ID.eq(COMPANIES.ID))
            .join(runs)
            .on(runs.ID.eq(state.LAST_RUN_ID))
            .and(runs.BUSINESS_NUMBER.eq(COMPANIES.BUSINESS_NUMBER))
            .join(observations)
            .on(observations.STEP_ID.eq(state.LAST_STEP_ID))
            .and(observations.RUN_ID.eq(state.LAST_RUN_ID))
            .join(held)
            .on(held.COMPANY_ID.eq(COMPANIES.ID))
            .and(held.INDUSTRY_ID.eq(observations.MATCHED_INDUSTRY_ID))
            .and(held.DELETED_AT.isNull)
            .join(INDUSTRIES)
            .on(INDUSTRIES.ID.eq(held.INDUSTRY_ID))
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.BUSINESS_NUMBER.eq(businessNumber.value))
            .and(COMPANIES.VERIFICATION_STATUS.eq("UNVERIFIED"))
            .and(COMPANIES.DELETED_AT.isNull)
            .and(CompanyMembershipPermissionSql.exists(COMPANIES.ID, accountId, CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE))
            .and(CompanyMembershipPermissionSql.exists(COMPANIES.ID, accountId, CompanyPermission.COMPANY_INFORMATION_EDIT))
            .and(state.SOURCE.eq("NARA_REGISTERED_INDUSTRIES"))
            .and(INDUSTRIES.CODE.isNotNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .and(INDUSTRIES.DELETED_AT.isNull)
            .orderBy(INDUSTRIES.CODE)
            .fetch {
                SignupRegisteredIndustryReadModel(
                    requireNotNull(it[INDUSTRIES.ID]),
                    requireNotNull(it[INDUSTRIES.CODE]),
                    requireNotNull(it[INDUSTRIES.NAME]),
                )
            }
    }

    /** 연결 보강 step이 성공할 때 기록한 snapshot 외에는 사용하지 않는다. */
    override fun findPinned(
        businessNumber: BusinessNumber,
        snapshotId: UUID,
    ): SignupCompanyProfileReportReadModel? = find(businessNumber, snapshotId)

    /** 최신 PROCESSED G2B snapshot을 결정한 뒤 exact 회사 관측을 읽는다. */
    override fun findLatest(businessNumber: BusinessNumber): SignupCompanyProfileReportReadModel? =
        try {
            val snapshotId =
                dsl
                    .select(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID)
                    .from(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                    .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SOURCE.eq(REPORT_SOURCE))
                    .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq(AUTHORITATIVE_STATUS))
                    .orderBy(
                        PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE.desc(),
                        PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSED_AT.desc(),
                        PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.desc(),
                    ).limit(1)
                    .fetchOne(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID)
                    ?: return null
            find(businessNumber, snapshotId)
        } catch (_: DataAccessException) {
            persistenceError("가입용 최신 회사 보고서를 조회할 수 없습니다.")
        }

    private fun find(
        businessNumber: BusinessNumber,
        snapshotId: UUID,
    ): SignupCompanyProfileReportReadModel? {
        return try {
            // 지정한 정상 보고서에서 요청 사업자번호와 일치하는 회사 한 곳만 찾는다.
            val company =
                dsl
                    .select(
                        PROCUREMENT_COMPANY_REPORT_COMPANIES.ID,
                        PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
                    ).from(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                    .join(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                    .on(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID))
                    .where(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(snapshotId))
                    .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER.eq(businessNumber.value))
                    .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SOURCE.eq(REPORT_SOURCE))
                    .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq(AUTHORITATIVE_STATUS))
                    .fetchOne()
                    ?: return null
            val companyId =
                company[PROCUREMENT_COMPANY_REPORT_COMPANIES.ID]
                    ?: persistenceError("가입용 보고서 회사 ID가 없습니다.")
            val snapshotDate =
                company[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE]
                    ?: persistenceError("가입용 보고서 기준일이 없습니다.")
            // 여러 면허 행의 금액 선택과 대표면허 집계는 DB 조회와 분리된 정책에 맡긴다.
            val capabilityRows =
                dsl
                    .select(
                        PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.SOURCE_ROW_NUMBER,
                        PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW,
                        PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPRESENTATIVE_LICENSE,
                    ).from(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS)
                    .where(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID.eq(companyId))
                    .orderBy(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.SOURCE_ROW_NUMBER)
                    .fetch { row ->
                        SignupCompanyCapabilityCandidate(
                            sourceRowNumber =
                                row[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.SOURCE_ROW_NUMBER]
                                    ?: persistenceError("가입용 시공능력 원본 행 번호가 없습니다."),
                            amountKrw = row[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW]?.toBigDecimal(),
                            representativeLicense = row[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPRESENTATIVE_LICENSE],
                        )
                    }
            val summary = SignupCompanyCapabilitySummaryPolicy.summarize(capabilityRows)
            // 실제로 존재하는 인증 행만 확인 근거를 부여하고, 없는 종류는 아래에서 UNKNOWN으로 채운다.
            val certificationRows =
                dsl
                    .select(
                        PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE,
                        PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS,
                    ).from(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS)
                    .where(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID.eq(companyId))
                    .fetch()
                    .associate { row ->
                        val type =
                            enumValue<ProcurementCompanyCertificationType>(
                                row[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE],
                                "가입용 기업 인증 종류가 올바르지 않습니다.",
                            )
                        type to
                            SignupCompanyCertificationReadModel(
                                status =
                                    enumValue(
                                        row[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS],
                                        "가입용 기업 인증 상태가 올바르지 않습니다.",
                                    ),
                                sourceSnapshotDate = snapshotDate,
                            )
                    }
            SignupCompanyProfileReportReadModel(
                amountKrw = summary.amountKrw,
                representativeLicenseStatus = summary.representativeLicenseStatus,
                capabilitySourceSnapshotDate = snapshotDate.takeIf { capabilityRows.isNotEmpty() },
                certifications =
                    ProcurementCompanyCertificationType.entries.associateWith { type ->
                        certificationRows[type] ?: SignupCompanyCertificationReadModel(SignupCompanyEvidenceStatus.UNKNOWN, null)
                    },
            )
        } catch (_: DataAccessException) {
            persistenceError("가입용 회사 보고서 관측을 조회할 수 없습니다.")
        }
    }

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(value ?: persistenceError(message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val REPORT_SOURCE = "G2B_REPORT"
        const val AUTHORITATIVE_STATUS = "PROCESSED"
    }
}
