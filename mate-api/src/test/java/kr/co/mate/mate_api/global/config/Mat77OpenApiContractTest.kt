package kr.co.mate.mate_api.global.config

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.hamcrest.Matchers.hasItems
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** MAT-77 web API의 path·status·security와 위험 필드 schema를 실제 springdoc 문서에서 고정한다. */
@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=openapi-test-token",
        "mate.internal-api.token-required=true",
    ],
)
class Mat77OpenApiContractTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `MAT77 endpoint의 method와 고유 success conflict limit status가 문서화된다`() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.paths['/api/v1/account-business-connections'].post.tags[0]").value("사업자 연결 API"))
            .andExpect(jsonPath("$.paths['/api/v1/account-business-connections'].post.responses['201']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/account-business-connections'].post.responses['409']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/account-business-connections/current'].get").exists())
            .andExpect(jsonPath("$.paths['/api/v1/account-business-connections/current'].delete").exists())
            .andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/profile-enrichment-runs'].post.tags[0]")
                    .value("회사 프로필 보강 API"),
            ).andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/profile-enrichment-runs'].post.responses['202']").exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/profile-enrichment-runs/{runId}'].get.responses['404']")
                    .exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/admin/procurement-company-report-snapshots'].post.tags[0]")
                    .value("조달업체 보고서 내부 API"),
            ).andExpect(
                jsonPath("$.paths['/api/v1/admin/procurement-company-report-snapshots'].post.responses['201']").exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/admin/procurement-company-report-snapshots'].post.responses['409']").exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/admin/procurement-company-report-snapshots'].post.responses['413']").exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/construction-capability-assessments'].get.tags[0]")
                    .value("회사 프로필 조회 API"),
            ).andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/construction-capability-assessments'].get").exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/construction-capability-assessments'].post.tags[0]")
                    .value("회사 프로필 수기 보완 API"),
            ).andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/construction-capability-assessments'].post.responses['201']")
                    .exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/api/v1/companies/{companyId}/construction-capability-assessments/{assessmentId}'].patch.responses['409']",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/api/v1/companies/{companyId}/construction-capability-assessments/{assessmentId}'].delete.responses['204']",
                ).exists(),
            ).andExpect(jsonPath("$.paths['/api/v1/companies/{companyId}/public-certifications'].get").exists())
            .andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/public-certifications/{certificationType}'].patch.responses['409']")
                    .exists(),
            ).andExpect(jsonPath("$.paths['/api/v1/companies/{companyId}/public-procurement-performances'].get").exists())
            .andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/profile-change-proposals'].get.tags[0]")
                    .value("회사 프로필 변경 제안 API"),
            ).andExpect(jsonPath("$.paths['/api/v1/companies/{companyId}/profile-change-proposals'].get").exists())
            .andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/profile-change-proposals/{proposalId}/decisions'].post.responses['409']")
                    .exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/bid-notices/{bidNoticeId}/construction-capability-limits'].get.tags[0]")
                    .value("입찰공고 시공능력 제한 API"),
            ).andExpect(
                jsonPath(
                    "$.paths['/api/v1/bid-notices/{bidNoticeId}/construction-capability-limits'].get.responses['404']",
                ).exists(),
            )
    }

    @Test
    fun `user internal public endpoint는 각각 JWT bearer와 무인증 security 경계를 문서화한다`() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(
                jsonPath("$.paths['/api/v1/account-business-connections/current'].get.security[0].userAccessJwt").exists(),
            ).andExpect(jsonPath("$.paths['/api/v1/account-business-connections/current'].get.responses['401']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/account-business-connections/current'].get.responses['403']").exists())
            .andExpect(
                jsonPath("$.paths['/api/v1/companies/{companyId}/profile-change-proposals'].get.security[0].userAccessJwt")
                    .exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/admin/procurement-company-report-snapshots'].post.security[0].bearerAuth").exists(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/admin/procurement-company-report-snapshots'].post.security[0].userAccessJwt")
                    .doesNotExist(),
            ).andExpect(
                jsonPath("$.paths['/api/v1/bid-notices/{bidNoticeId}/construction-capability-limits'].get.security")
                    .doesNotExist(),
            )
    }

    @Test
    fun `progress version nullable manual values report count의 위험 schema가 명시된다`() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(
                jsonPath(
                    "$.components.schemas.AccountBusinessConnectionEnrichmentRunResponse.properties.totalSteps.example",
                ).value(3),
            ).andExpect(
                jsonPath("$.components.schemas.AccountBusinessConnectionEnrichmentRunResponse.properties.completedSteps.description")
                    .isNotEmpty,
            ).andExpect(jsonPath("$.components.schemas.CompanyProfileEnrichmentStepResponse.properties.attemptCount.maximum").value(4))
            .andExpect(
                jsonPath("$.components.schemas.CompanyConstructionCapabilityAssessmentResponse.properties.version.minimum").value(1),
            ).andExpect(
                jsonPath("$.components.schemas.CompanyConstructionCapabilityAssessmentResponse.properties.amountKrw.description")
                    .isNotEmpty,
            ).andExpect(
                jsonPath("$.components.schemas.CompanyConstructionCapabilityAssessmentResponse.properties.assessmentYear.type")
                    .value(hasItems("integer", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.CreateCompanyCapabilityAssessmentRequest.required")
                    .value(hasItems("representativeLicense")),
            ).andExpect(
                jsonPath("$.components.schemas.CreateCompanyCapabilityAssessmentRequest.properties.representativeLicense.type")
                    .value(hasItems("boolean", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.UpdateCompanyCapabilityAssessmentRequest.required")
                    .value(hasItems("representativeLicense")),
            ).andExpect(
                jsonPath("$.components.schemas.UpdateCompanyCapabilityAssessmentRequest.properties.representativeLicense.type")
                    .value(hasItems("boolean", "null")),
            ).andExpect(jsonPath("$.components.schemas.CompanyPublicCertificationResponse.properties.version.minimum").value(0))
            .andExpect(
                jsonPath("$.components.schemas.UpdateCompanyPublicCertificationRequest.required")
                    .value(hasItems("value", "expectedVersion")),
            ).andExpect(
                jsonPath("$.components.schemas.UpdateCompanyPublicCertificationRequest.properties.value.type")
                    .value(hasItems("boolean", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.CompanyProfileProposalItemDecisionRequest.properties.expectedVersion.description")
                    .isNotEmpty,
            ).andExpect(
                jsonPath("$.components.schemas.CompanyProfileProposalItemResponse.properties.version.description")
                    .value(org.hamcrest.Matchers.containsString("proposal item version")),
            ).andExpect(
                jsonPath("$.components.schemas.CompanyProfileProposalItemResponse.properties.currentTargetVersion.description")
                    .value(org.hamcrest.Matchers.containsString("조회 시점의 최신 target version")),
            ).andExpect(
                jsonPath("$.components.schemas.ProcurementCompanyReportSnapshotResponse.properties.successRowCount.description")
                    .isNotEmpty,
            ).andExpect(
                jsonPath("$.components.schemas.ProcurementCompanyReportSnapshotResponse.properties.contentDigestPrefix.description")
                    .value(org.hamcrest.Matchers.containsString("full digest가 아님")),
            )
    }
}
