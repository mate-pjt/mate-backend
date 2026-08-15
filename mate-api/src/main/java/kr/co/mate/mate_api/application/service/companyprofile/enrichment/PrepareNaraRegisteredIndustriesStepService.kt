package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupResult
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolutionRequest
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceSourceSystem
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryObservationCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryResolutionStatus
import kr.co.mate.mate_api.domain.companyprofile.industry.NaraRegisteredIndustryPreparationPolicy
import kr.co.mate.mate_api.domain.companyprofile.industry.NaraRegisteredIndustryPreparationValidation
import kr.co.mate.mate_api.domain.companyprofile.industry.NaraRegisteredIndustryRawValue
import org.springframework.stereotype.Service
import java.time.OffsetDateTime

/** target lookup·HTTP 조회·중복 검증·exact current resolution을 transaction 밖에서 조정한다. */
@Service
class PrepareNaraRegisteredIndustriesStepService(
    private val targetPort: CompanyProfileEnrichmentTargetBusinessNumberPort,
    private val lookupPort: NaraRegisteredIndustryLookupPort,
    private val resolver: IndustryReferenceResolver,
) {
    /** exact target 조회 뒤 외부 호출과 전체 row resolution을 transaction 밖에서 완료한다. */
    fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation {
        val target = targetPort.findFor(claim) ?: return CompanyProfileEnrichmentStepExecution(NO_DATA)
        return when (val result = lookupPort.findAllByBusinessNumber(target.value)) {
            is NaraRegisteredIndustryLookupResult.NoData -> CompanyProfileEnrichmentStepExecution(NO_DATA)
            is NaraRegisteredIndustryLookupResult.IdentityMismatch ->
                CompanyProfileEnrichmentStepExecution(
                    status = CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
                    failureCategory = IDENTITY_MISMATCH_CATEGORY,
                )

            is NaraRegisteredIndustryLookupResult.ProviderFailure ->
                CompanyProfileEnrichmentStepExecution(
                    status =
                        if (result.category.retryable) {
                            CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE
                        } else {
                            CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE
                        },
                    failureCategory = result.category.name,
                )

            is NaraRegisteredIndustryLookupResult.Found -> prepareFound(result)
        }
    }

    private fun prepareFound(result: NaraRegisteredIndustryLookupResult.Found): CompanyProfileEnrichmentStepPreparation {
        val rows =
            result.rows.map { row ->
                NaraRegisteredIndustryRawValue(
                    registrationOrder = row.registrationOrder,
                    code = row.code,
                    sourceName = row.sourceName,
                    normalizedSourceName = row.sourceName?.let(IndustryNameNormalizer::normalize)?.takeIf(String::isNotEmpty),
                    representative = row.representative,
                )
            }
        if (NaraRegisteredIndustryPreparationPolicy.validate(rows) ==
            NaraRegisteredIndustryPreparationValidation.PermanentConflict
        ) {
            return CompanyProfileEnrichmentStepExecution(
                status = CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                failureCategory = CONTRADICTORY_DUPLICATE_CATEGORY,
            )
        }
        return NaraRegisteredIndustriesPreparation(
            observedAt = result.checkedAt,
            observations = rows.map(::resolve),
        )
    }

    private fun resolve(row: NaraRegisteredIndustryRawValue): CompanyIndustryObservationCandidate {
        val resolution =
            resolver.resolve(
                IndustryReferenceResolutionRequest(
                    sourceSystem = IndustryReferenceSourceSystem.NARA_COMPANY,
                    legalRegime = null,
                    rawCode = row.code,
                    rawName = row.sourceName,
                ),
            )
        val resolutionValues = resolution.toObservationResolution()
        return CompanyIndustryObservationCandidate(
            registrationOrder = row.registrationOrder,
            rawCode = row.code,
            rawName = row.sourceName,
            representative = row.representative,
            normalizedSourceName = row.normalizedSourceName,
            resolutionStatus = resolutionValues.status,
            resolutionKind = resolutionValues.kind,
            matchedIndustryId = resolutionValues.industryId,
            mappingId = null,
        )
    }

    private fun IndustryReferenceResolution.toObservationResolution(): ObservationResolution =
        when (this) {
            is IndustryReferenceResolution.Resolved ->
                if (matchMethod in CURRENT_METHODS && mappingId == null) {
                    ObservationResolution(CompanyIndustryResolutionStatus.RESOLVED, matchMethod, target.id)
                } else {
                    ObservationResolution(CompanyIndustryResolutionStatus.UNMAPPED, null, null)
                }

            is IndustryReferenceResolution.Ambiguous,
            is IndustryReferenceResolution.AmbiguousMeaning,
            -> ObservationResolution(CompanyIndustryResolutionStatus.AMBIGUOUS, null, null)

            is IndustryReferenceResolution.Unmapped ->
                ObservationResolution(CompanyIndustryResolutionStatus.UNMAPPED, null, null)
        }

    private data class ObservationResolution(
        val status: CompanyIndustryResolutionStatus,
        val kind: IndustryReferenceMatchMethod?,
        val industryId: Long?,
    )

    private companion object {
        val NO_DATA = CompanyProfileEnrichmentStepStatus.NO_DATA
        val CURRENT_METHODS = setOf(IndustryReferenceMatchMethod.CURRENT_CODE, IndustryReferenceMatchMethod.CURRENT_NAME)
        const val IDENTITY_MISMATCH_CATEGORY = "NARA_INDUSTRY_IDENTITY_MISMATCH"
        const val CONTRADICTORY_DUPLICATE_CATEGORY = "NARA_INDUSTRY_DUPLICATE_CONFLICT"
    }
}

/** raw 값 전체를 redacted 문자열 표현으로 fenced transaction까지 전달하는 준비 결과다. */
class NaraRegisteredIndustriesPreparation(
    val observedAt: OffsetDateTime,
    val observations: List<CompanyIndustryObservationCandidate>,
) : CompanyProfileEnrichmentStepPreparation {
    init {
        require(observations.isNotEmpty() && observations.size <= 2000) { "Prepared NARA industries must be bounded" }
    }

    override fun toString(): String =
        "NaraRegisteredIndustriesPreparation(observedAt=$observedAt, observationCount=${observations.size}, values=[REDACTED])"
}
