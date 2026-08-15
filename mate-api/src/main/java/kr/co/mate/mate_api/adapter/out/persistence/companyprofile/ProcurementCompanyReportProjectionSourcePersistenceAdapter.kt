package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourcePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportProjectionSourceResult
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityKey
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCandidate
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import kr.co.mate.mate_api.global.exception.CompanyProfileProjectionErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.util.UUID

/** PROCESSED snapshot과 exact business number만 사용해 개인정보 없는 projection 후보를 읽는다. */
@Repository
class ProcurementCompanyReportProjectionSourcePersistenceAdapter(
    private val dsl: DSLContext,
) : ProcurementCompanyReportProjectionSourcePort {
    override fun load(
        snapshotId: UUID,
        companyId: Long,
    ): ProcurementCompanyReportProjectionSourceResult {
        val businessNumber =
            dsl
                .select(COMPANIES.BUSINESS_NUMBER)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .fetchOne(COMPANIES.BUSINESS_NUMBER)
                ?: return ProcurementCompanyReportProjectionSourceResult.CompanyNotFound
        return loadAuthoritative(
            tx = dsl,
            snapshotId = snapshotId,
            businessNumber = businessNumber.trim(),
            missingReportCompanyIsEmpty = true,
        )
    }

    /** 상위 jOOQ callback에서 step에 고정된 snapshot과 exact 사업자번호의 후보만 읽는다. */
    fun load(
        tx: DSLContext,
        snapshotId: UUID,
        businessNumber: String,
    ): ProcurementCompanyReportProjectionSourceResult =
        loadAuthoritative(
            tx = tx,
            snapshotId = snapshotId,
            businessNumber = businessNumber,
            missingReportCompanyIsEmpty = false,
        )

    private fun loadAuthoritative(
        tx: DSLContext,
        snapshotId: UUID,
        businessNumber: String,
        missingReportCompanyIsEmpty: Boolean,
    ): ProcurementCompanyReportProjectionSourceResult {
        val snapshot =
            tx
                .select(
                    PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
                    PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSED_AT,
                ).from(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(snapshotId))
                .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq("PROCESSED"))
                .fetchOne()
                ?: return ProcurementCompanyReportProjectionSourceResult.NotAuthoritative
        val reportCompanyId =
            tx
                .select(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID)
                .from(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                .where(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(snapshotId))
                .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER.eq(businessNumber))
                .fetchOne(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID)
                ?: return if (missingReportCompanyIsEmpty) {
                    ProcurementCompanyReportProjectionSourceResult.Authoritative(
                        snapshotId = snapshotId,
                        snapshotDate =
                            required(
                                snapshot[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE],
                                "보고서 projection 날짜가 없습니다.",
                            ),
                        processedAt =
                            required(
                                snapshot[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSED_AT],
                                "보고서 projection 완료시각이 없습니다.",
                            ),
                        capabilities = emptyList(),
                        certifications = emptyList(),
                    )
                } else {
                    ProcurementCompanyReportProjectionSourceResult.CompanyNotFound
                }

        return ProcurementCompanyReportProjectionSourceResult.Authoritative(
            snapshotId = snapshotId,
            snapshotDate = required(snapshot[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE], "보고서 projection 날짜가 없습니다."),
            processedAt = required(snapshot[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSED_AT], "보고서 projection 완료시각이 없습니다."),
            capabilities = findCapabilities(tx, reportCompanyId),
            certifications = findCertifications(tx, reportCompanyId),
        )
    }

    /** 한 회사의 비정상 고카디널리티를 501번째 row에서 감지하고 조용히 잘라내지 않는다. */
    private fun findCapabilities(
        tx: DSLContext,
        reportCompanyId: Long,
    ): List<CompanyProfileCapabilityCandidate> {
        val candidates =
            tx
                .select(
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.ID,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPRESENTATIVE_LICENSE,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RESOLVED_DISPLAY_SUBCATEGORY_NAME,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID,
                    PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID,
                    PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
                    INDUSTRIES.NAME,
                ).from(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS)
                .join(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                .on(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID.eq(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID))
                .join(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
                .on(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID))
                .join(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID))
                .where(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID.eq(reportCompanyId))
                .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID.isNotNull)
                .and(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW.isNotNull)
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .orderBy(
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID.asc(),
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME.asc(),
                ).limit(MAX_CAPABILITY_CANDIDATES_PER_COMPANY + 1)
                .fetch(::toCapabilityCandidate)
        if (candidates.size > MAX_CAPABILITY_CANDIDATES_PER_COMPANY) {
            throw MateException(CompanyProfileProjectionErrorCode.SOURCE_LIMIT_EXCEEDED)
        }
        return candidates
    }

    private fun findCertifications(
        tx: DSLContext,
        reportCompanyId: Long,
    ): List<CompanyProfileCertificationCandidate> =
        tx
            .select(
                PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.ID,
                PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE,
                PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS,
                PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
            ).from(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS)
            .join(PROCUREMENT_COMPANY_REPORT_COMPANIES)
            .on(PROCUREMENT_COMPANY_REPORT_COMPANIES.ID.eq(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID))
            .join(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
            .on(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID))
            .where(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID.eq(reportCompanyId))
            .orderBy(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE.asc())
            .fetch(::toCertificationCandidate)

    private fun toCapabilityCandidate(record: Record): CompanyProfileCapabilityCandidate {
        val industryId = required(record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID], "보고서 capability target이 없습니다.")
        return CompanyProfileCapabilityCandidate(
            key =
                CompanyProfileCapabilityKey(
                    displayIndustryId = industryId,
                    normalizedSourceName =
                        required(
                            record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME],
                            "보고서 capability source key가 없습니다.",
                        ),
                ),
            assessmentSubjectName =
                record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RESOLVED_DISPLAY_SUBCATEGORY_NAME]
                    ?: required(record[INDUSTRIES.NAME], "보고서 capability 표시 업종명이 없습니다."),
            amountKrw =
                required(
                    record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW],
                    "보고서 capability 금액이 없습니다.",
                ).toBigDecimal(),
            representativeLicense = record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPRESENTATIVE_LICENSE],
            snapshotId = required(record[PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID], "보고서 capability snapshot이 없습니다."),
            observationId = required(record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.ID], "보고서 capability observation이 없습니다."),
            snapshotDate = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE], "보고서 capability 관측일이 없습니다."),
        )
    }

    private fun toCertificationCandidate(record: Record): CompanyProfileCertificationCandidate =
        CompanyProfileCertificationCandidate(
            type = enumValue(record[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE], "보고서 인증 종류가 올바르지 않습니다."),
            status = enumValue(record[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS], "보고서 인증 상태가 올바르지 않습니다."),
            snapshotId = required(record[PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID], "보고서 인증 snapshot이 없습니다."),
            observationId = required(record[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.ID], "보고서 인증 observation이 없습니다."),
            snapshotDate = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE], "보고서 인증 관측일이 없습니다."),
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
        /** 정상 업종 수보다 충분히 크고 한 회사 transaction을 제한하는 명시적 read bound다. */
        const val MAX_CAPABILITY_CANDIDATES_PER_COMPANY = 500
    }
}
