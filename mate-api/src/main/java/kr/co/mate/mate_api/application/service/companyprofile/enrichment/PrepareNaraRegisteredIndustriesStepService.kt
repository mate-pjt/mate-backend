package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileLookupStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatusEvidence
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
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

/** 보강 대상 사업자번호를 확인하고 나라장터 회사 기본정보와 업종을 저장 가능한 결과로 준비한다. */
@Service
class PrepareNaraRegisteredIndustriesStepService(
    private val targetPort: CompanyProfileEnrichmentTargetBusinessNumberPort,
    private val basicLookupPort: NaraCompanyBasicInformationLookupPort,
    private val lookupPort: NaraRegisteredIndustryLookupPort,
    private val resolver: IndustryReferenceResolver,
    private val ntsPort: NtsBusinessVerificationPort,
) {
    /** 짧은 저장 작업 전에 외부 조회와 업종 해석을 모두 끝낸다. */
    fun prepare(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentStepPreparation {
        // 현재 작업이 가리키는 사업자번호가 없으면 외부 API를 호출하지 않고 자료 없음으로 끝낸다.
        val target = targetPort.findFor(claim) ?: return CompanyProfileEnrichmentStepExecution(NO_DATA)
        // 가입은 화면에 보여 줄 회사 기본정보도 모으고, 관리자 갱신은 업종만 새로 확인한다.
        return when (claim.triggerType) {
            CompanyProfileEnrichmentTriggerType.SIGNUP -> {
                val profile = prepareSignup(target.value)
                // 가입 작업의 최초 시도에서만 조회한다. 나라장터 재시도와 화면 갱신은 저장된 상태를 유지한다.
                if (claim.attemptCount != 1) return profile
                val status = findBusinessStatus(target.value) ?: return profile
                SignupBusinessStatusPreparation(status, profile)
            }
            CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH -> prepareIndustries(target.value, signupProfile = null)
        }
    }

    private fun findBusinessStatus(businessNumber: String): NtsBusinessStatus? =
        try {
            val result = ntsPort.findStatus(businessNumber)
            NtsBusinessStatusEvidence(result.statusCode, result.checkedAt).status
        } catch (_: OfficialBusinessVerificationException) {
            // 미설정과 외부 장애는 영업 중으로 간주하지 않고 기존 회사 조회 결과만 제공한다.
            null
        }

    /** 회사 기본정보를 먼저 확보해 뒤따르는 업종 조회가 실패해도 가입 확인값은 보존한다. */
    private fun prepareSignup(businessNumber: String): CompanyProfileEnrichmentStepPreparation =
        when (val basic = basicLookupPort.findBasicByBusinessNumber(businessNumber)) {
            is NaraCompanyBasicInformationLookupResult.ProviderFailure ->
                CompanyProfileEnrichmentStepExecution(
                    status =
                        if (basic.category.retryable) {
                            CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE
                        } else {
                            CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE
                        },
                    failureCategory = basic.category.name,
                )

            is NaraCompanyBasicInformationLookupResult.NotRegistered ->
                NaraRegisteredIndustriesPreparation(
                    observedAt = basic.checkedAt,
                    observations = emptyList(),
                    signupProfile =
                        SignupNaraCompanyBasicProfile(
                            lookupStatus = SignupCompanyBasicProfileLookupStatus.NOT_REGISTERED,
                            companyName = null,
                            representativeName = null,
                            baseAddress = null,
                            detailAddress = null,
                            telephoneNumber = null,
                            observedAt = basic.checkedAt,
                        ),
                    execution = CompanyProfileEnrichmentStepExecution(NO_DATA),
                )

            is NaraCompanyBasicInformationLookupResult.Found ->
                prepareIndustries(
                    businessNumber = businessNumber,
                    signupProfile =
                        SignupNaraCompanyBasicProfile(
                            lookupStatus = SignupCompanyBasicProfileLookupStatus.REGISTERED,
                            companyName = basic.companyName,
                            representativeName = basic.representativeName,
                            baseAddress = basic.baseAddress,
                            detailAddress = basic.detailAddress,
                            telephoneNumber = basic.telephoneNumber,
                            observedAt = basic.checkedAt,
                        ),
                )
        }

    /** 업종 조회 결과를 재시도 가능 실패, 영구 실패, 정상 관측으로 구분한다. */
    private fun prepareIndustries(
        businessNumber: String,
        signupProfile: SignupNaraCompanyBasicProfile?,
    ): CompanyProfileEnrichmentStepPreparation =
        when (val result = lookupPort.findAllByBusinessNumber(businessNumber)) {
            is NaraRegisteredIndustryLookupResult.NoData ->
                withSignupProfile(
                    result.checkedAt,
                    signupProfile,
                    CompanyProfileEnrichmentStepExecution(NO_DATA),
                )
            is NaraRegisteredIndustryLookupResult.IdentityMismatch ->
                withSignupProfile(
                    result.checkedAt,
                    signupProfile,
                    CompanyProfileEnrichmentStepExecution(
                        status = CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH,
                        failureCategory = IDENTITY_MISMATCH_CATEGORY,
                    ),
                )

            is NaraRegisteredIndustryLookupResult.ProviderFailure ->
                withSignupProfile(
                    result.checkedAt,
                    signupProfile,
                    CompanyProfileEnrichmentStepExecution(
                        status =
                            if (result.category.retryable) {
                                CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE
                            } else {
                                CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE
                            },
                        failureCategory = result.category.name,
                    ),
                )

            is NaraRegisteredIndustryLookupResult.Found -> prepareFound(result, signupProfile)
        }

    /** 같은 업종의 모순된 대표 여부를 거부하고 각 원본 행을 현재 업종 기준으로 해석한다. */
    private fun prepareFound(
        result: NaraRegisteredIndustryLookupResult.Found,
        signupProfile: SignupNaraCompanyBasicProfile?,
    ): CompanyProfileEnrichmentStepPreparation {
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
            return withSignupProfile(
                result.checkedAt,
                signupProfile,
                CompanyProfileEnrichmentStepExecution(
                    status = CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                    failureCategory = CONTRADICTORY_DUPLICATE_CATEGORY,
                ),
            )
        }
        return NaraRegisteredIndustriesPreparation(
            observedAt = result.checkedAt,
            observations = rows.map(::resolve),
            signupProfile = signupProfile,
            execution = CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.SUCCESS),
        )
    }

    private fun withSignupProfile(
        industryObservedAt: OffsetDateTime,
        signupProfile: SignupNaraCompanyBasicProfile?,
        execution: CompanyProfileEnrichmentStepExecution,
    ): CompanyProfileEnrichmentStepPreparation =
        signupProfile?.let {
            NaraRegisteredIndustriesPreparation(
                observedAt = industryObservedAt,
                observations = emptyList(),
                signupProfile = it,
                execution = execution,
            )
        } ?: execution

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

/** 나라장터 실패 시에도 독립적으로 확인한 국세청 사업자 상태를 같은 가입 작업에 전달한다. */
class SignupBusinessStatusPreparation(
    val status: NtsBusinessStatus,
    val profile: CompanyProfileEnrichmentStepPreparation,
) : CompanyProfileEnrichmentStepPreparation

/** 외부에서 확인한 업종과 선택적 가입 회사정보를 민감값 노출 없이 짧은 저장 작업에 전달한다. */
class NaraRegisteredIndustriesPreparation(
    val observedAt: OffsetDateTime,
    val observations: List<CompanyIndustryObservationCandidate>,
    val signupProfile: SignupNaraCompanyBasicProfile? = null,
    val execution: CompanyProfileEnrichmentStepExecution =
        CompanyProfileEnrichmentStepExecution(CompanyProfileEnrichmentStepStatus.SUCCESS),
) : CompanyProfileEnrichmentStepPreparation {
    init {
        require(observations.size <= 2000) { "Prepared NARA industries must be bounded" }
        require(observations.isNotEmpty() || signupProfile != null) {
            "Prepared NARA result requires industries or signup company information"
        }
    }

    override fun toString(): String =
        "NaraRegisteredIndustriesPreparation(observedAt=$observedAt, observationCount=${observations.size}, " +
            "hasSignupProfile=${signupProfile != null}, status=${execution.status}, values=[REDACTED])"
}

/** 나라장터에서 확인된 가입용 기본정보를 업종 원문과 분리해 completion transaction까지 전달한다. */
class SignupNaraCompanyBasicProfile(
    val lookupStatus: SignupCompanyBasicProfileLookupStatus,
    val companyName: String?,
    val representativeName: String?,
    val baseAddress: String?,
    val detailAddress: String?,
    val telephoneNumber: String?,
    val observedAt: OffsetDateTime,
) {
    override fun toString(): String = "SignupNaraCompanyBasicProfile(lookupStatus=$lookupStatus, values=[REDACTED])"
}
