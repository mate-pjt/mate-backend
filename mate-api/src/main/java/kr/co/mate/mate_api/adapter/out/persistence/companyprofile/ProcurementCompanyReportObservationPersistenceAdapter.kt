package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportBatchWriteResult
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFailureWriteModel
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportObservationWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportRowWriteModel
import kr.co.mate.mate_api.application.port.out.companyprofile.WriteProcurementCompanyReportObservationsCommand
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCapabilityMergeDecision
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCapabilityObservation
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationMergeDecision
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationObservation
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportObservationMergePolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_FAILURES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Query
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** DB observation을 읽고 pure merge policy의 판정에 따라 bounded persistence plan을 실행한다. */
@Repository
class ProcurementCompanyReportObservationPersistenceAdapter(
    private val dsl: DSLContext,
) : ProcurementCompanyReportObservationWritePort {
    override fun write(command: WriteProcurementCompanyReportObservationsCommand): ProcurementCompanyReportBatchWriteResult {
        val newCompanyCount = insertCompanies(command)
        val companyIds = findCompanyIds(command)
        val certificationStatuses = findCertificationStatuses(companyIds.values)
        val capabilityFingerprints = findCapabilityFingerprints(command.rows, companyIds)
        val certificationsToInsert = mutableListOf<CertificationInsert>()
        val capabilitiesToInsert = mutableListOf<CapabilityInsert>()
        val failures = command.failures.toMutableList()
        var successRowCount = 0
        var duplicateRowCount = 0

        command.rows.forEach { row ->
            val companyId = companyIds[row.businessNumber] ?: persistenceError("보고서 company ID가 없습니다.")
            val expectedCertifications = row.certifications.associate { it.type to it.status }
            val storedCertifications = certificationStatuses.getOrPut(companyId, ::mutableMapOf)
            if (storedCertifications.isNotEmpty() && storedCertifications.size != EXPECTED_CERTIFICATION_COUNT) {
                persistenceError("보고서 company 인증 관측 수가 올바르지 않습니다.")
            }
            when (
                ProcurementCompanyReportObservationMergePolicy.decideCertification(
                    storedCertifications,
                    expectedCertifications,
                )
            ) {
                ProcurementCompanyCertificationMergeDecision.CONFLICT -> {
                    failures +=
                        rowFailure(
                            row.capability.sourceRowNumber,
                            CERTIFICATION_CONFLICT,
                            "회사별 기업 인증 값이 서로 충돌합니다.",
                        )
                    return@forEach
                }

                ProcurementCompanyCertificationMergeDecision.NEW -> {
                    row.certifications.forEach { certification ->
                        certificationsToInsert += CertificationInsert(companyId, certification)
                        storedCertifications[certification.type] = certification.status
                    }
                }

                ProcurementCompanyCertificationMergeDecision.SAME -> Unit
            }

            val capability = row.capability
            val capabilityKey = CapabilityKey(companyId, capability.normalizedSourceName)
            val existingFingerprint = capabilityFingerprints[capabilityKey]
            when (
                ProcurementCompanyReportObservationMergePolicy.decideCapability(
                    existingFingerprint,
                    capability.rowFingerprint,
                )
            ) {
                ProcurementCompanyCapabilityMergeDecision.DUPLICATE -> duplicateRowCount += 1
                ProcurementCompanyCapabilityMergeDecision.CONFLICT ->
                    failures +=
                        rowFailure(
                            capability.sourceRowNumber,
                            CAPABILITY_CONFLICT,
                            "같은 회사와 면허업종의 관측값이 서로 충돌합니다.",
                        )

                ProcurementCompanyCapabilityMergeDecision.NEW -> {
                    capabilitiesToInsert += CapabilityInsert(companyId, capability)
                    capabilityFingerprints[capabilityKey] = capability.rowFingerprint
                    successRowCount += 1
                }
            }
        }

        insertCertifications(certificationsToInsert.asSequence(), command)
        insertCapabilities(capabilitiesToInsert.asSequence(), command)
        insertFailures(failures.asSequence(), command)
        return ProcurementCompanyReportBatchWriteResult(
            totalRowCount = command.rows.size + command.failures.size,
            successRowCount = successRowCount,
            failureRowCount = failures.size,
            duplicateRowCount = duplicateRowCount,
            newCompanyCount = newCompanyCount,
        )
    }

    private fun insertCompanies(command: WriteProcurementCompanyReportObservationsCommand): Int =
        executeBatch(
            command.rows
                .asSequence()
                .distinctBy { it.businessNumber }
                .map { row ->
                    dsl
                        .insertInto(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                        .set(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID, command.snapshotId)
                        .set(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER, row.businessNumber)
                        .set(PROCUREMENT_COMPANY_REPORT_COMPANIES.RAW_COMPANY_NAME, row.rawCompanyName)
                        .set(PROCUREMENT_COMPANY_REPORT_COMPANIES.RAW_COMPANY_TYPE, row.rawCompanyType)
                        .set(PROCUREMENT_COMPANY_REPORT_COMPANIES.CREATED_AT, command.createdAt)
                        .onConflict(
                            PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID,
                            PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER,
                        ).doNothing()
                },
        )

    private fun findCompanyIds(command: WriteProcurementCompanyReportObservationsCommand): Map<String, Long> {
        if (command.rows.isEmpty()) return emptyMap()
        val companyIds = mutableMapOf<String, Long>()
        command.rows
            .asSequence()
            .map { it.businessNumber }
            .distinct()
            .chunked(WRITE_BATCH_SIZE)
            .forEach { businessNumbers ->
                dsl
                    .select(
                        PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER,
                        PROCUREMENT_COMPANY_REPORT_COMPANIES.ID,
                    ).from(PROCUREMENT_COMPANY_REPORT_COMPANIES)
                    .where(PROCUREMENT_COMPANY_REPORT_COMPANIES.SNAPSHOT_ID.eq(command.snapshotId))
                    .and(PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER.`in`(businessNumbers))
                    .fetch()
                    .forEach { record ->
                        val businessNumber =
                            record[PROCUREMENT_COMPANY_REPORT_COMPANIES.BUSINESS_NUMBER]
                                ?: persistenceError("보고서 company 사업자번호가 없습니다.")
                        val id =
                            record[PROCUREMENT_COMPANY_REPORT_COMPANIES.ID]
                                ?: persistenceError("보고서 company ID가 없습니다.")
                        companyIds[businessNumber] = id
                    }
            }
        return companyIds
    }

    private fun findCertificationStatuses(
        companyIds: Collection<Long>,
    ): MutableMap<Long, MutableMap<ProcurementCompanyCertificationType, ProcurementCompanyCertificationStatus>> {
        val statuses =
            mutableMapOf<Long, MutableMap<ProcurementCompanyCertificationType, ProcurementCompanyCertificationStatus>>()
        companyIds.chunked(WRITE_BATCH_SIZE).forEach { ids ->
            dsl
                .select(
                    PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID,
                    PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE,
                    PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS,
                ).from(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS)
                .where(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID.`in`(ids))
                .fetch()
                .forEach { record ->
                    val companyId =
                        record[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID]
                            ?: persistenceError("보고서 company ID가 없습니다.")
                    val type =
                        enumValue<ProcurementCompanyCertificationType>(
                            record[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE],
                            "보고서 인증 유형이 올바르지 않습니다.",
                        )
                    val status =
                        enumValue<ProcurementCompanyCertificationStatus>(
                            record[PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS],
                            "보고서 인증 상태가 올바르지 않습니다.",
                        )
                    statuses.getOrPut(companyId, ::mutableMapOf)[type] = status
                }
        }
        return statuses
    }

    /** 이번 batch에 등장한 복합 key만 조회해 결과 메모리를 batch size 이하로 제한한다. */
    private fun findCapabilityFingerprints(
        rows: List<ProcurementCompanyReportRowWriteModel>,
        companyIds: Map<String, Long>,
    ): MutableMap<CapabilityKey, String> {
        val fingerprints = mutableMapOf<CapabilityKey, String>()
        val keys =
            rows
                .map { row ->
                    CapabilityKey(
                        companyIds[row.businessNumber] ?: persistenceError("보고서 company ID가 없습니다."),
                        row.capability.normalizedSourceName,
                    )
                }.distinct()
        keys.chunked(WRITE_BATCH_SIZE).forEach { batchKeys ->
            dsl
                .select(
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME,
                    PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.ROW_FINGERPRINT,
                ).from(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS)
                .where(
                    DSL
                        .row(
                            PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID,
                            PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME,
                        ).`in`(
                            batchKeys.map { key -> DSL.row(key.companyId, key.normalizedSourceName) },
                        ),
                ).fetch()
                .forEach { record ->
                    val companyId =
                        record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID]
                            ?: persistenceError("보고서 company ID가 없습니다.")
                    val normalizedName =
                        record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME]
                            ?: persistenceError("보고서 normalized 업종명이 없습니다.")
                    val fingerprint =
                        record[PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.ROW_FINGERPRINT]
                            ?: persistenceError("보고서 row fingerprint가 없습니다.")
                    fingerprints[CapabilityKey(companyId, normalizedName)] = fingerprint
                }
        }
        return fingerprints
    }

    private fun insertCapabilities(
        values: Sequence<CapabilityInsert>,
        command: WriteProcurementCompanyReportObservationsCommand,
    ) {
        executeBatch(
            values.map { value ->
                val capability = value.capability
                dsl
                    .insertInto(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPORT_COMPANY_ID, value.companyId)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.SOURCE_ROW_NUMBER, capability.sourceRowNumber)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.ROW_FINGERPRINT, capability.rowFingerprint)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RAW_INDUSTRY_NAME, capability.rawIndustryName)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.NORMALIZED_SOURCE_NAME, capability.normalizedSourceName)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RAW_AMOUNT_TEXT, capability.rawAmountText)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.AMOUNT_KRW, capability.amountKrw)
                    .set(
                        PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RAW_REPRESENTATIVE_LICENSE,
                        capability.rawRepresentativeLicense,
                    ).set(
                        PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.REPRESENTATIVE_LICENSE,
                        capability.representativeLicense,
                    ).set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.MAPPING_STATUS, capability.mappingStatus.name)
                    .set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.TARGET_INDUSTRY_ID, capability.targetIndustryId)
                    .set(
                        PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.INDUSTRY_REFERENCE_MAPPING_ID,
                        capability.industryReferenceMappingId,
                    ).set(
                        PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.RESOLVED_DISPLAY_SUBCATEGORY_NAME,
                        capability.resolvedDisplaySubcategoryName,
                    ).set(PROCUREMENT_COMPANY_CAPABILITY_OBSERVATIONS.CREATED_AT, command.createdAt)
            },
        )
    }

    private fun insertCertifications(
        values: Sequence<CertificationInsert>,
        command: WriteProcurementCompanyReportObservationsCommand,
    ) {
        executeBatch(
            values.map { value ->
                val certification = value.certification
                dsl
                    .insertInto(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS)
                    .set(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.REPORT_COMPANY_ID, value.companyId)
                    .set(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.SOURCE_ROW_NUMBER, certification.sourceRowNumber)
                    .set(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CERTIFICATION_TYPE, certification.type.name)
                    .set(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.RAW_VALUE, certification.rawValue)
                    .set(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.NORMALIZED_STATUS, certification.status.name)
                    .set(PROCUREMENT_COMPANY_CERTIFICATION_OBSERVATIONS.CREATED_AT, command.createdAt)
            },
        )
    }

    private fun insertFailures(
        failures: Sequence<ProcurementCompanyReportFailureWriteModel>,
        command: WriteProcurementCompanyReportObservationsCommand,
    ) {
        executeBatch(
            failures.map { failure ->
                dsl
                    .insertInto(PROCUREMENT_COMPANY_REPORT_FAILURES)
                    .set(PROCUREMENT_COMPANY_REPORT_FAILURES.SNAPSHOT_ID, command.snapshotId)
                    .set(PROCUREMENT_COMPANY_REPORT_FAILURES.SOURCE_ROW_NUMBER, failure.sourceRowNumber)
                    .set(PROCUREMENT_COMPANY_REPORT_FAILURES.ERROR_CODE, failure.errorCode)
                    .set(PROCUREMENT_COMPANY_REPORT_FAILURES.FIELD_NAME, failure.fieldName)
                    .set(PROCUREMENT_COMPANY_REPORT_FAILURES.FAILURE_MESSAGE, failure.failureMessage)
                    .set(PROCUREMENT_COMPANY_REPORT_FAILURES.EVIDENCE_DIGEST_PREFIX, failure.evidenceDigestPrefix)
                    .set(PROCUREMENT_COMPANY_REPORT_FAILURES.CREATED_AT, command.createdAt)
            },
        )
    }

    private fun rowFailure(
        sourceRowNumber: Int,
        errorCode: String,
        message: String,
    ) = ProcurementCompanyReportFailureWriteModel(
        sourceRowNumber = sourceRowNumber,
        errorCode = errorCode,
        fieldName = null,
        failureMessage = message,
        evidenceDigestPrefix = null,
    )

    private fun executeBatch(queries: Sequence<Query>): Int =
        queries.chunked(WRITE_BATCH_SIZE).sumOf { batch -> dsl.batch(batch).execute().sum() }

    /** DB enum 문자열 누락·불일치를 원문 노출 없는 persistence 내부 오류로 변환한다. */
    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T =
        runCatching { enumValueOf<T>(value ?: persistenceError(message)) }
            .getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class CapabilityKey(
        val companyId: Long,
        val normalizedSourceName: String,
    )

    private data class CapabilityInsert(
        val companyId: Long,
        val capability: ProcurementCompanyCapabilityObservation,
    )

    private data class CertificationInsert(
        val companyId: Long,
        val certification: ProcurementCompanyCertificationObservation,
    )

    private companion object {
        const val WRITE_BATCH_SIZE = 500
        const val EXPECTED_CERTIFICATION_COUNT = 3
        const val CERTIFICATION_CONFLICT = "CERTIFICATION_CONFLICT"
        const val CAPABILITY_CONFLICT = "CAPABILITY_OBSERVATION_CONFLICT"
    }
}
