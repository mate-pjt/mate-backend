package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryProviderFailureCategory
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustrySourceRow
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileLookupStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime
import java.util.UUID

class PrepareNaraRegisteredIndustriesStepServiceTest {
    @Test
    fun `SIGNUP은 업종 조회가 실패해도 먼저 확인한 회사 기본정보를 적용 준비에 보존한다`() {
        val basic =
            NaraCompanyBasicInformationLookupResult.Found(
                NOW.minusSeconds(1),
                "메이트건설",
                "대표자",
                "서울시",
                "상세주소",
                "02-0000-0000",
            )
        val prepared =
            signupService(
                basic,
                NaraRegisteredIndustryLookupResult.ProviderFailure(
                    NOW,
                    NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE,
                ),
            ).prepare(claim(CompanyProfileEnrichmentTriggerType.SIGNUP)) as NaraRegisteredIndustriesPreparation

        assertThat(prepared.signupProfile?.companyName).isEqualTo("메이트건설")
        assertThat(prepared.signupProfile?.representativeName).isEqualTo("대표자")
        assertThat(prepared.signupProfile?.observedAt).isEqualTo(NOW.minusSeconds(1))
        assertThat(prepared.observedAt).isEqualTo(NOW)
        assertThat(prepared.observations).isEmpty()
        assertThat(prepared.execution.status).isEqualTo(CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE)
        assertThat(prepared.toString()).doesNotContain("메이트건설", "대표자", "서울시", "상세주소", "02-0000-0000")
    }

    @Test
    fun `SIGNUP 기본정보 provider 실패는 재시도 가능 여부에 따라 분류한다`() {
        val transientFailure =
            NaraCompanyBasicInformationLookupResult.ProviderFailure(
                NOW,
                NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE,
            )
        val permanentFailure =
            NaraCompanyBasicInformationLookupResult.ProviderFailure(
                NOW,
                NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED,
            )

        val transient = signupService(transientFailure, NaraRegisteredIndustryLookupResult.NoData(NOW)).prepare(claim(SIGNUP))
        val permanent = signupService(permanentFailure, NaraRegisteredIndustryLookupResult.NoData(NOW)).prepare(claim(SIGNUP))

        assertThat((transient as CompanyProfileEnrichmentStepExecution).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE)
        assertThat(transient.failureCategory).isEqualTo(NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE.name)
        assertThat((permanent as CompanyProfileEnrichmentStepExecution).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE)
        assertThat(permanent.failureCategory).isEqualTo(NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED.name)
        assertThat(transientFailure.checkedAt).isEqualTo(NOW)
        assertThat(permanentFailure.category).isEqualTo(NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED)
    }

    @Test
    fun `SIGNUP 나라장터 미등록은 빈 기본정보의 정상 미등록 근거로 보존한다`() {
        val prepared =
            signupService(
                NaraCompanyBasicInformationLookupResult.NotRegistered(NOW),
                NaraRegisteredIndustryLookupResult.NoData(NOW),
            ).prepare(claim(CompanyProfileEnrichmentTriggerType.SIGNUP)) as NaraRegisteredIndustriesPreparation

        assertThat(prepared.signupProfile?.lookupStatus).isEqualTo(SignupCompanyBasicProfileLookupStatus.NOT_REGISTERED)
        assertThat(prepared.execution.status).isEqualTo(CompanyProfileEnrichmentStepStatus.NO_DATA)
    }

    @Test
    fun `Found는 current resolution만 관측 후보로 만들고 unknown successor 결과는 unmapped로 낮춘다`() {
        val service =
            service(
                rows = listOf(row(1, "1000", "현재업종"), row(2, "2000", "구업종")),
                resolver =
                    IndustryReferenceResolver { request ->
                        if (request.rawCode == "1000") {
                            IndustryReferenceResolution.Resolved(
                                target = IndustryReferenceTarget(10, "1000", "현재업종"),
                                matchMethod = IndustryReferenceMatchMethod.CURRENT_CODE,
                                mappingId = null,
                                displaySubcategoryName = null,
                                normalizedSourceName = null,
                            )
                        } else {
                            IndustryReferenceResolution.Resolved(
                                target = IndustryReferenceTarget(20, "2999", "승계업종"),
                                matchMethod = IndustryReferenceMatchMethod.OFFICIAL_SUCCESSOR,
                                mappingId = 1,
                                displaySubcategoryName = "구업종",
                                normalizedSourceName = "구업종",
                            )
                        }
                    },
            )

        val prepared = service.prepare(claim()) as NaraRegisteredIndustriesPreparation
        val defaultSuccess = NaraRegisteredIndustriesPreparation(NOW, prepared.observations)

        assertThat(prepared.observations[0].matchedIndustryId).isEqualTo(10)
        assertThat(prepared.observations[1].resolutionStatus.name).isEqualTo("UNMAPPED")
        assertThat(defaultSuccess.execution.status).isEqualTo(CompanyProfileEnrichmentStepStatus.SUCCESS)
    }

    @Test
    fun `null 대 non-null name duplicate는 허용하지만 representative 충돌은 permanent다`() {
        val resolver = IndustryReferenceResolver { IndustryReferenceResolution.Unmapped(null) }
        val valid = service(listOf(row(1, "1000", null, true), row(2, "1000", "현재업종", true)), resolver)
        val conflict = service(listOf(row(1, "1000", null, true), row(2, "1000", "현재업종", false)), resolver)

        assertThat(valid.prepare(claim())).isInstanceOf(NaraRegisteredIndustriesPreparation::class.java)
        assertThat((conflict.prepare(claim()) as CompanyProfileEnrichmentStepExecution).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE)
    }

    @Test
    fun `no data identity mismatch와 provider failure는 common step outcome으로 안전하게 분류한다`() {
        val noData = service(NaraRegisteredIndustryLookupResult.NoData(NOW)).prepare(claim())
        val mismatch = service(NaraRegisteredIndustryLookupResult.IdentityMismatch(NOW)).prepare(claim())
        val transient =
            service(
                NaraRegisteredIndustryLookupResult.ProviderFailure(
                    NOW,
                    NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE,
                ),
            ).prepare(claim())
        val permanent =
            service(
                NaraRegisteredIndustryLookupResult.ProviderFailure(
                    NOW,
                    NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED,
                ),
            ).prepare(claim())

        assertThat((noData as CompanyProfileEnrichmentStepExecution).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.NO_DATA)
        assertThat((mismatch as CompanyProfileEnrichmentStepExecution).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH)
        assertThat((transient as CompanyProfileEnrichmentStepExecution).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE)
        assertThat((permanent as CompanyProfileEnrichmentStepExecution).status)
            .isEqualTo(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE)
    }

    private fun service(
        rows: List<NaraRegisteredIndustrySourceRow>,
        resolver: IndustryReferenceResolver,
    ) = service(NaraRegisteredIndustryLookupResult.Found(NOW, rows), resolver)

    private fun service(
        result: NaraRegisteredIndustryLookupResult,
        resolver: IndustryReferenceResolver = IndustryReferenceResolver { IndustryReferenceResolution.Unmapped(null) },
    ) = PrepareNaraRegisteredIndustriesStepService(
        CompanyProfileEnrichmentTargetBusinessNumberPort { CompanyProfileEnrichmentTargetBusinessNumber("1234567891") },
        NaraCompanyBasicInformationLookupPort { error("ADMIN refresh must not query signup basic company information") },
        NaraRegisteredIndustryLookupPort { result },
        resolver,
    )

    private fun signupService(
        basic: NaraCompanyBasicInformationLookupResult,
        industries: NaraRegisteredIndustryLookupResult,
    ) = PrepareNaraRegisteredIndustriesStepService(
        CompanyProfileEnrichmentTargetBusinessNumberPort { CompanyProfileEnrichmentTargetBusinessNumber("1234567891") },
        NaraCompanyBasicInformationLookupPort { basic },
        NaraRegisteredIndustryLookupPort { industries },
        IndustryReferenceResolver { IndustryReferenceResolution.Unmapped(null) },
    )

    private fun row(
        order: Int,
        code: String,
        name: String?,
        representative: Boolean = false,
    ) = NaraRegisteredIndustrySourceRow(order, code, name, representative)

    private fun claim(triggerType: CompanyProfileEnrichmentTriggerType = CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH) =
        CompanyProfileEnrichmentStepClaim(
            stepId = UUID.randomUUID(),
            runId = UUID.randomUUID(),
            type = CompanyProfileEnrichmentStepType.NARA_REGISTERED_INDUSTRIES,
            attemptCount = 1,
            leaseOwner = UUID.randomUUID(),
            triggerType = triggerType,
            accountBusinessConnectionId = UUID.randomUUID().takeIf { triggerType == CompanyProfileEnrichmentTriggerType.SIGNUP },
            companyId = 1L.takeIf { triggerType == CompanyProfileEnrichmentTriggerType.ADMIN_REFRESH },
        )

    private companion object {
        val SIGNUP = CompanyProfileEnrichmentTriggerType.SIGNUP
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T00:00:00Z")
    }
}
