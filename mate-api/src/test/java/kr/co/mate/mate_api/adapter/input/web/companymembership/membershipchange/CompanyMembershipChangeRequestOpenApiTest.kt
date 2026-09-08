package kr.co.mate.mate_api.adapter.input.web.companymembership.membershipchange

import kr.co.mate.mate_api.TestcontainersConfiguration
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

@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=openapi-test-token", "mate.internal-api.token-required=true"])
class CompanyMembershipChangeRequestOpenApiTest {
    @Autowired private lateinit var mockMvc: MockMvc

    @Test
    fun `request paths statuses and public schemas are published`() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.paths['/api/v1/company-memberships/{membershipId}/change-requests'].post.responses['201']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/company-memberships/{membershipId}/change-requests'].post.responses['200']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/company-memberships/{membershipId}/change-requests'].post.responses['409']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/companies/{companyId}/membership-change-requests'].get").exists())
            .andExpect(jsonPath("$.paths['/api/v1/me/membership-change-requests'].get").exists())
            .andExpect(jsonPath("$.paths['/api/v1/company-membership-change-requests/{changeRequestId}'].get").exists())
            .andExpect(jsonPath("$.paths['/api/v1/company-membership-change-requests/{changeRequestId}/decisions'].post").exists())
            .andExpect(jsonPath("$.paths['/api/v1/company-membership-change-requests/{changeRequestId}/cancellations'].post").exists())
            .andExpect(jsonPath("$.components.schemas.CreateCompanyMembershipChangeRequest.properties.requestKey.format").value("uuid"))
            .andExpect(jsonPath("$.components.schemas.CreateCompanyMembershipChangeRequest.properties.companyId").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CreateCompanyMembershipChangeRequest.properties.actorAccountId").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CompanyMembershipChangeRequestResponse.properties.issuerPermissions").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CompanyMembershipChangeRequestResponse.properties.requestVersion").exists())
            .andExpect(
                jsonPath("$.components.schemas.CompanyTeamMemberCapabilitiesResponse.properties.canRequestPermissionChange").exists(),
            ).andExpect(
                jsonPath("$.components.schemas.CompanyTeamMemberCapabilitiesResponse.properties.canAppointSelfRepresentative").exists(),
            )
    }
}
