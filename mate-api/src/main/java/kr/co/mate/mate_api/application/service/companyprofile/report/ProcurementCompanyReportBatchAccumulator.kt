package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFailureWriteModel
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportRowWriteModel
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolutionRequest
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCapabilityObservation
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationObservation
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportMappingStatus
import org.springframework.stereotype.Component

/** 한 bounded parser event batch만 validation·resolution하여 persistence candidate로 변환한다. */
@Component
class ProcurementCompanyReportBatchAccumulator(
    private val fieldPolicy: ProcurementCompanyReportFieldPolicy,
    private val industryReferenceResolver: IndustryReferenceResolver,
) {
    /** parser event 하나를 즉시 변환해 raw row 목록 없이 bounded pending batch에 누적한다. */
    internal fun accumulate(
        batch: PendingProcurementCompanyReportBatch,
        event: ProcurementCompanyReportParseEvent,
    ) {
        when (event) {
            is ProcurementCompanyReportParseEvent.RowFailure -> batch.failures += event.failure
            is ProcurementCompanyReportParseEvent.DataRow ->
                when (val fieldResult = fieldPolicy.parse(event.row)) {
                    is ProcurementCompanyReportFieldResult.Failure -> batch.failures += fieldResult.failure
                    is ProcurementCompanyReportFieldResult.Success -> batch.rows += fieldResult.row.toWriteModel()
                }
        }
    }

    /** configured capacity를 넘지 않게 pipeline이 채울 빈 pending batch를 만든다. */
    internal fun startBatch(capacity: Int): PendingProcurementCompanyReportBatch = PendingProcurementCompanyReportBatch(capacity)

    private fun ProcurementCompanyReportValidatedRow.toWriteModel(): ProcurementCompanyReportRowWriteModel {
        val resolved = resolve(this)
        return ProcurementCompanyReportRowWriteModel(
            businessNumber = businessNumber,
            rawCompanyName = rawCompanyName,
            rawCompanyType = rawCompanyType,
            capability =
                ProcurementCompanyCapabilityObservation(
                    sourceRowNumber = sourceRowNumber,
                    rowFingerprint = capabilityFingerprint,
                    rawIndustryName = rawIndustryName,
                    normalizedSourceName = normalizedSourceName,
                    rawAmountText = rawAmountText,
                    amountKrw = amountKrw,
                    rawRepresentativeLicense = rawRepresentativeLicense,
                    representativeLicense = representativeLicense,
                    mappingStatus = resolved.status,
                    targetIndustryId = resolved.targetIndustryId,
                    industryReferenceMappingId = resolved.mappingId,
                    resolvedDisplaySubcategoryName = resolved.displaySubcategoryName,
                ),
            certifications =
                listOf(
                    ProcurementCompanyCertificationObservation(
                        sourceRowNumber,
                        ProcurementCompanyCertificationType.WOMEN_OWNED,
                        rawWomenCertification,
                        womenCertification,
                    ),
                    ProcurementCompanyCertificationObservation(
                        sourceRowNumber,
                        ProcurementCompanyCertificationType.DISABLED_OWNED,
                        rawDisabledCertification,
                        disabledCertification,
                    ),
                    ProcurementCompanyCertificationObservation(
                        sourceRowNumber,
                        ProcurementCompanyCertificationType.SOCIAL_ENTERPRISE,
                        rawSocialCertification,
                        socialCertification,
                    ),
                ),
        )
    }

    private fun resolve(row: ProcurementCompanyReportValidatedRow): ResolvedIndustryReference {
        val resolution =
            industryReferenceResolver.resolve(
                IndustryReferenceResolutionRequest(
                    sourceSystem = IndustryReferenceSourceSystem.G2B_REPORT,
                    legalRegime = null,
                    rawCode = null,
                    rawName = row.rawIndustryName,
                ),
            )
        return when (resolution) {
            is IndustryReferenceResolution.Resolved ->
                ResolvedIndustryReference(
                    status = resolution.matchMethod.toMappingStatus(),
                    targetIndustryId = resolution.target.id,
                    mappingId = resolution.mappingId,
                    displaySubcategoryName = resolution.displaySubcategoryName,
                )

            is IndustryReferenceResolution.Ambiguous ->
                ResolvedIndustryReference(ProcurementCompanyReportMappingStatus.AMBIGUOUS, null, null, null)

            is IndustryReferenceResolution.AmbiguousMeaning ->
                ResolvedIndustryReference(ProcurementCompanyReportMappingStatus.AMBIGUOUS, null, null, null)

            is IndustryReferenceResolution.Unmapped ->
                ResolvedIndustryReference(ProcurementCompanyReportMappingStatus.UNMAPPED, null, null, null)
        }
    }

    private fun IndustryReferenceMatchMethod.toMappingStatus(): ProcurementCompanyReportMappingStatus =
        when (this) {
            IndustryReferenceMatchMethod.CURRENT_CODE -> ProcurementCompanyReportMappingStatus.CURRENT_CODE
            IndustryReferenceMatchMethod.CURRENT_NAME -> ProcurementCompanyReportMappingStatus.CURRENT_NAME
            IndustryReferenceMatchMethod.OFFICIAL_ALIAS -> ProcurementCompanyReportMappingStatus.OFFICIAL_ALIAS
            IndustryReferenceMatchMethod.OFFICIAL_SUCCESSOR -> ProcurementCompanyReportMappingStatus.OFFICIAL_SUCCESSOR
        }

    private data class ResolvedIndustryReference(
        val status: ProcurementCompanyReportMappingStatus,
        val targetIndustryId: Long?,
        val mappingId: Long?,
        val displaySubcategoryName: String?,
    )
}

/** raw parser event를 즉시 소비하며 하나의 writer 호출로 이전될 pending batch다. */
internal class PendingProcurementCompanyReportBatch(
    capacity: Int,
) {
    val rows = ArrayList<ProcurementCompanyReportRowWriteModel>(capacity)
    val failures = ArrayList<ProcurementCompanyReportFailureWriteModel>()

    val size: Int
        get() = rows.size + failures.size

    fun finish(): ProcurementCompanyReportObservationBatch = ProcurementCompanyReportObservationBatch(size, rows, failures)
}

/** 동시에 보관하는 row candidate 수가 configured batch size 이하인 persistence 입력이다. */
data class ProcurementCompanyReportObservationBatch(
    val totalRowCount: Int,
    val rows: List<ProcurementCompanyReportRowWriteModel>,
    val failures: List<ProcurementCompanyReportFailureWriteModel>,
) {
    init {
        require(totalRowCount == rows.size + failures.size)
    }

    override fun toString(): String =
        "ProcurementCompanyReportObservationBatch(totalRowCount=$totalRowCount, rowCount=${rows.size}, " +
            "failureCount=${failures.size}, observations=[REDACTED])"
}
