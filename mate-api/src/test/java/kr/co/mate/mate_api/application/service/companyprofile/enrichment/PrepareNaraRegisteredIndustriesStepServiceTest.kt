package kr.co.mate.mate_api.application.service.companyprofile.enrichment

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessStatusResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentStepClaim
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumberPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupPort
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryProviderFailureCategory
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustrySourceRow
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupBusinessStatusWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.SignupCompanyBasicProfileLookupStatus
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentTriggerType
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import java.time.OffsetDateTime
import java.util.UUID

class PrepareNaraRegisteredIndustriesStepServiceTest {
    private val ntsPort = mock(NtsBusinessVerificationPort::class.java)

    @BeforeEach
    fun setUp() {
        doThrow(OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NTS_UNAVAILABLE))
            .`when`(ntsPort)
            .findStatus("1234567891")
    }

    @Test
    fun `첫 시도가 만료되면 폐업을 다시 확인하고 저장 후에는 재조회하지 않는다`() {
        doReturn(NtsBusinessStatusResult("03", NOW)).`when`(ntsPort).findStatus("1234567891")
        val claim = claim(SIGNUP)
        val saved = mutableListOf<Pair<UUID, NtsBusinessStatus>>()
        val service =
            signupService(
                NaraCompanyBasicInformationLookupResult.ProviderFailure(
                    NOW,
                    NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE,
                ),
                NaraRegisteredIndustryLookupResult.NoData(NOW),
                hasBusinessStatus = { saved.isNotEmpty() },
            )
        val executor =
            NaraRegisteredIndustriesStepExecutor(
                service,
                mock(ApplyNaraRegisteredIndustriesStepService::class.java),
                SignupBusinessStatusWritePort { id, status -> saved.add(id to status) },
            )

        // 첫 응답을 받은 뒤 실행 기한이 만료되어 저장 단계까지 가지 못했다.
        executor.prepare(claim)
        assertThat(saved).isEmpty()
        val retry = claim.copy(attemptCount = 2)
        val execution = executor.applyWithinFence(retry, executor.prepare(retry))
        val nextRetry = claim.copy(attemptCount = 3)
        executor.applyWithinFence(nextRetry, executor.prepare(nextRetry))

        assertThat(execution.status).isEqualTo(CompanyProfileEnrichmentStepStatus.TRANSIENT_FAILURE)
        assertThat(saved).containsExactly(claim.runId to NtsBusinessStatus.CLOSED)
        verify(ntsPort, times(2)).findStatus("1234567891")
    }

    @Test
    fun `관리자 갱신에서는 가입용 국세청 상태를 조회하지 않는다`() {
        service(NaraRegisteredIndustryLookupResult.NoData(NOW)).prepare(claim())

        verifyNoInteractions(ntsPort)
    }

    @Test
    fun `가입 시 국세청과 업종 조회가 실패해도 영업 중으로 간주하지 않고 회사 기본정보를 보존한다`() {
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
        verify(ntsPort).findStatus("1234567891")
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
        ntsPort,
    )

    private fun signupService(
        basic: NaraCompanyBasicInformationLookupResult,
        industries: NaraRegisteredIndustryLookupResult,
        hasBusinessStatus: () -> Boolean = { false },
    ) = PrepareNaraRegisteredIndustriesStepService(
        CompanyProfileEnrichmentTargetBusinessNumberPort {
            CompanyProfileEnrichmentTargetBusinessNumber("1234567891", hasBusinessStatus())
        },
        NaraCompanyBasicInformationLookupPort { basic },
        NaraRegisteredIndustryLookupPort { industries },
        IndustryReferenceResolver { IndustryReferenceResolution.Unmapped(null) },
        ntsPort,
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
