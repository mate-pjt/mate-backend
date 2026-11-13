package kr.co.mate.mate_api.global.config

import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.responses.ApiResponses
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.hasItems
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springdoc.core.customizers.OperationCustomizer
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
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=test-ingestion-token",
        "mate.internal-api.token-required=true",
        "mate.auth.google.client-id=test-google-client",
        "mate.auth.google.client-secret=test-google-secret",
        "mate.auth.oauth-security.encryption-key=QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8=",
    ],
)
class OpenApiConfigTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var operationCustomizer: OperationCustomizer

    @Autowired
    private lateinit var requestMappingHandlerMapping: RequestMappingHandlerMapping

    @Test
    fun apiDocs_bidDetail_siteExplanationPropertyMatchesWireName() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.components.schemas.EligibilityResponse.properties.isSiteExplanationRequired").exists())
            .andExpect(jsonPath("$.components.schemas.EligibilityResponse.properties.siteExplanationRequired").doesNotExist())
            .andExpect(
                jsonPath("$.components.schemas.EligibilityResponse.properties.siteExplanationRequirement.description")
                    .value(containsString("참가자격 판정이 아니다")),
            ).andExpect(
                jsonPath("$.components.schemas.ScheduleResponse.properties.siteExplanationAvailability.description")
                    .value(containsString("null을 불필요 또는 일시 미정으로 추정할 수 없다")),
            )
    }

    @DisplayName("회사 등록 OpenAPI는 증명서 법적 입력을 받지 않고 nullable 출처와 비교 결과를 노출한다")
    @Test
    fun apiDocs_companyRegistration_containsCertificateSourceContract() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.components.schemas.CreateCompanyRegistrationRequest.properties.proposalId").exists())
            .andExpect(jsonPath("$.components.schemas.CreateCompanyRegistrationRequest.properties.companyName").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CreateCompanyRegistrationRequest.properties.baseAddress").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CreateCompanyRegistrationRequest.properties.detailAddress").doesNotExist())
            .andExpect(
                jsonPath("$.components.schemas.CompanyRegistrationProposalResponse.required")
                    .value(hasItems("companyName", "baseAddress")),
            ).andExpect(
                jsonPath("$.components.schemas.BusinessRegistrationFieldsResponse.required")
                    .value(hasItems("companyName", "businessAddress")),
            ).andExpect(
                jsonPath(
                    "$.components.schemas.CompanyRegistrationPublicInformationComparisonResponse.properties.source.type",
                ).value("string"),
            ).andExpect(
                jsonPath(
                    "$.components.schemas.CompanyRegistrationPublicInformationComparisonResponse.properties.companyNameDiffers.type",
                ).value(containsInAnyOrder("boolean", "null")),
            ).andExpect(
                jsonPath(
                    "$.components.schemas.CompanyRegistrationPublicInformationComparisonResponse.properties.businessAddressDiffers.type",
                ).value(containsInAnyOrder("boolean", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.SignupCompanyProfileResponse.properties.companyInformationSource.type")
                    .value(containsInAnyOrder("string", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.SignupCompanyProfileResponse.properties.telephoneNumberSource.type")
                    .value(containsInAnyOrder("string", "null")),
            )
    }

    @DisplayName("회사 서류함 OpenAPI는 권한이 필요한 bounded page와 안전한 표시 metadata만 노출한다")
    @Test
    fun apiDocs_companyDocumentBox_containsFocusedContract() {
        val operationPath = "$.paths['/api/v1/companies/{companyId}/documents'].get"

        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$operationPath.security[0].userAccessJwt").exists())
            .andExpect(jsonPath("$operationPath.parameters[?(@.name == 'page')].schema.minimum").value(hasItem(0)))
            .andExpect(jsonPath("$operationPath.parameters[?(@.name == 'page')].schema.default").value(hasItem(0)))
            .andExpect(jsonPath("$operationPath.parameters[?(@.name == 'size')].schema.minimum").value(hasItem(1)))
            .andExpect(jsonPath("$operationPath.parameters[?(@.name == 'size')].schema.maximum").value(hasItem(100)))
            .andExpect(jsonPath("$operationPath.parameters[?(@.name == 'size')].schema.default").value(hasItem(20)))
            .andExpect(
                jsonPath("$.components.schemas.CompanyDocumentBoxPageResponse.required")
                    .value(hasItems("content", "page", "size", "totalElements", "totalPages")),
            ).andExpect(
                jsonPath("$.components.schemas.CompanyDocumentBoxItemResponse.required")
                    .value(
                        hasItems(
                            "documentId",
                            "documentType",
                            "versionId",
                            "versionNumber",
                            "status",
                            "filename",
                            "contentType",
                            "sizeBytes",
                            "pageCount",
                            "uploaderDisplayName",
                            "uploadedAt",
                            "modifiedAt",
                            "current",
                        ),
                    ),
            ).andExpect(jsonPath("$.components.schemas.CompanyDocumentBoxItemResponse.properties.storageBucket").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CompanyDocumentBoxItemResponse.properties.storageKey").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CompanyDocumentBoxItemResponse.properties.failureCode").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CompanyDocumentBoxItemResponse.properties.extractedFields").doesNotExist())
    }

    @DisplayName("관련 최근공고 OpenAPI는 공개 Slice의 nullable과 paging 계약만 노출한다")
    @Test
    fun apiDocs_relatedBidNotices_containsFocusedPublicContract() {
        val operationPath = "$.paths['/api/v1/bid-notices/{bidNoticeId}/related-notices'].get"

        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$operationPath.security").doesNotExist())
            .andExpect(
                jsonPath("$operationPath.parameters[?(@.name == 'bidClsfcNo')].schema.pattern")
                    .value(hasItem("^(0|[1-9][0-9]{0,49})$")),
            ).andExpect(
                jsonPath("$operationPath.parameters[?(@.name == 'page')].schema.minimum").value(hasItem(0)),
            ).andExpect(
                jsonPath("$operationPath.parameters[?(@.name == 'page')].schema.default").value(hasItem(0)),
            ).andExpect(
                jsonPath("$operationPath.parameters[?(@.name == 'size')].schema.minimum").value(hasItem(1)),
            ).andExpect(
                jsonPath("$operationPath.parameters[?(@.name == 'size')].schema.maximum").value(hasItem(100)),
            ).andExpect(
                jsonPath("$operationPath.parameters[?(@.name == 'size')].schema.default").value(hasItem(20)),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeResponse.required")
                    .value(hasItems("relationType", "items", "page", "size", "hasNext")),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeResponse.properties.relationType.type")
                    .value(containsInAnyOrder("string", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeResponse.properties.relationType.enum").doesNotExist(),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.bidClsfcNo.type")
                    .value(containsInAnyOrder("string", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.required")
                    .value(
                        containsInAnyOrder(
                            "bidNoticeId",
                            "bidClsfcNo",
                            "knownClassificationCount",
                            "noticeName",
                            "bidType",
                            "participationRegionDisplayName",
                            "noticePublishedAt",
                            "projectAmount",
                            "projectAmountAvailability",
                        ),
                    ),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.participationRegionDisplayName.type")
                    .value(containsInAnyOrder("string", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.noticePublishedAt.type")
                    .value(containsInAnyOrder("string", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.noticePublishedAt.format")
                    .value("date-time"),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.projectAmount.type")
                    .value(containsInAnyOrder("integer", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.projectAmount.format")
                    .value("int64"),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.projectAmountAvailability.type")
                    .value("string"),
            ).andExpect(
                jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.projectAmountAvailability.enum")
                    .value(
                        containsInAnyOrder(
                            "PROVIDED",
                            "NOT_EVALUATED",
                            "SOURCE_NOT_PROVIDED",
                            "NOT_APPLICABLE",
                            "INCOMPLETE_INPUT",
                            "INVALID_SOURCE",
                        ),
                    ),
            ).andExpect(jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.orderingRegionName").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.estimatedPrice").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.score").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.percentage").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.RelatedBidNoticeItemResponse.properties.weight").doesNotExist())
    }

    @DisplayName("OpenAPI 문서는 공통 에러 응답과 internal API Bearer 보안 스키마를 포함한다")
    @Test
    fun apiDocs_internalApi_containsCommonResponsesAndBearerSecurity() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
            .andExpect(jsonPath("$.components.securitySchemes.userAccessJwt.type").value("http"))
            .andExpect(jsonPath("$.components.securitySchemes.userAccessJwt.bearerFormat").value("JWT"))
            .andExpect(jsonPath("$.components.securitySchemes.refreshCookieAuth.type").value("apiKey"))
            .andExpect(jsonPath("$.components.securitySchemes.refreshCookieAuth.in").value("cookie"))
            .andExpect(jsonPath("$.components.securitySchemes.refreshCookieAuth.name").value("mate_refresh_token"))
            .andExpect(jsonPath("$.components.securitySchemes.oauthCompletionCookieAuth").doesNotExist())
            .andExpect(
                jsonPath("$.paths['/api/v1/auth/oauth/google/session-completions'].post.description")
                    .value(org.hamcrest.Matchers.containsString("mate_oauth_attempt_{flowId}")),
            ).andExpect(
                jsonPath("$.paths['/api/v1/auth/oauth/google/session-completions'].post.parameters[?(@.name == 'flowId')].required")
                    .value(org.hamcrest.Matchers.contains(true)),
            ).andExpect(
                jsonPath("$.paths['/api/v1/auth/oauth/google/session-completions'].post.parameters[?(@.name == 'Origin')].required")
                    .value(org.hamcrest.Matchers.contains(true)),
            ).andExpect(jsonPath("$.paths['/api/v1/auth/token/refresh'].post.security[0].refreshCookieAuth").exists())
            .andExpect(jsonPath("$.paths['/api/v1/auth/logout'].post.security[0]").isEmpty())
            .andExpect(jsonPath("$.paths['/api/v1/auth/logout'].post.security[1].refreshCookieAuth").exists())
            .andExpect(jsonPath("$.paths['/api/v1/auth/login']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/signup']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/email-verifications']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/email-verifications/{verificationId}/resend']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/email-verifications/{verificationId}/confirm']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/bid-notices'].get.security").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/industries'].get.security").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.AdminBidNoticeListItemResponse.properties.notice").exists())
            .andExpect(jsonPath("$.components.schemas.AdminBidNoticeListItemResponse.properties.row").exists())
            .andExpect(jsonPath("$.components.schemas.AdminBidNoticeListItemResponse.properties.management").exists())
            .andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListItemResponse.required")
                    .value(hasItems("notice", "row", "management")),
            ).andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.required")
                    .value(
                        hasItems(
                            "kind",
                            "bidClsfcNo",
                            "knownClassificationCount",
                            "observedAt",
                            "baseAmount",
                            "baseAmountAvailability",
                        ),
                    ),
            ).andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.kind.enum")
                    .value(containsInAnyOrder("NOTICE", "CLASSIFICATION")),
            ).andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.bidClsfcNo.type")
                    .value(containsInAnyOrder("string", "null")),
            ).andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.knownClassificationCount.type")
                    .value("integer"),
            ).andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.observedAt.type")
                    .value(containsInAnyOrder("string", "null")),
            ).andExpect(jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.observedAt.format").value("date-time"))
            .andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.baseAmount.type")
                    .value(containsInAnyOrder("integer", "null")),
            ).andExpect(jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.baseAmount.format").value("int64"))
            .andExpect(
                jsonPath("$.components.schemas.AdminBidNoticeListRowResponse.properties.baseAmountAvailability.enum")
                    .value(
                        containsInAnyOrder(
                            "PROVIDED",
                            "NOT_EVALUATED",
                            "SOURCE_NOT_PROVIDED",
                            "NOT_APPLICABLE",
                            "INCOMPLETE_INPUT",
                            "INVALID_SOURCE",
                        ),
                    ),
            ).andExpect(
                jsonPath("$.components.schemas.EligibilityResponse.required")
                    .value(hasItems("isLocalRestricted", "isIndustryRestricted")),
            ).andExpect(
                jsonPath("$.components.schemas.EligibilityResponse.properties.isLocalRestricted.type").value("boolean"),
            ).andExpect(
                jsonPath("$.components.schemas.EligibilityResponse.properties.isLocalRestricted.description")
                    .value(
                        "마지막 정상 참가가능지역 수집으로 확정한 지역 제한 여부. " +
                            "정상 수집 이력이 없을 때 false는 기존 계약 유지를 위한 기본값이며 " +
                            "participationRegionCollectionState와 함께 해석한다.",
                    ),
            ).andExpect(
                jsonPath("$.components.schemas.EligibilityResponse.properties.isIndustryRestricted.type").value("boolean"),
            ).andExpect(
                jsonPath("$.components.schemas.EligibilityResponse.properties.isIndustryRestricted.description")
                    .value(
                        "마지막 정상 면허제한 수집으로 확정한 업종 제한 여부. " +
                            "정상 수집 이력이 없을 때 false는 기존 계약 유지를 위한 기본값이며 " +
                            "licenseLimitCollectionState와 함께 해석한다.",
                    ),
            ).andExpect(jsonPath("$.components.schemas.AdminBidNoticeAuditEventItemResponse.properties.manualExecutionId").exists())
            .andExpect(jsonPath("$.components.schemas.AdminBidNoticeAuditEventItemResponse.properties.commandId").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/email-verifications']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/email-verifications/{verificationId}/resend']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/email-verifications/{verificationId}/confirm']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/signup']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/login']").doesNotExist())
            .andExpect(jsonPath("$.paths['/api/v1/auth/token/refresh'].post.tags[0]").value("브라우저 세션 API"))
            .andExpect(jsonPath("$.paths['/api/v1/auth/token/refresh'].post.summary").value("브라우저 세션 갱신"))
            .andExpect(jsonPath("$.paths['/api/v1/auth/token/refresh'].post.description").isNotEmpty)
            .andExpect(jsonPath("$.paths['/api/v1/auth/token/refresh'].post.responses['401']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/auth/token/refresh'].post.responses['403']").exists())
            .andExpect(jsonPath("$.paths['/api/v1/auth/logout'].post.summary").value("현재 브라우저 로그아웃"))
            .andExpect(jsonPath("$.paths['/api/v1/auth/logout'].post.responses['403']").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['400'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['401'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['403'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['500'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.security[0].bearerAuth").exists())
            .andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['400'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['401'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['403'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['500'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.security[0].bearerAuth",
                ).exists(),
            )
    }

    @Test
    fun `removed customer password and email verification routes have no MVC mapping`() {
        val mappedPaths =
            requestMappingHandlerMapping.handlerMethods.keys
                .flatMap { it.pathPatternsCondition?.patternValues.orEmpty() }

        assertThat(mappedPaths).doesNotContain(
            "/api/v1/auth/login",
            "/api/v1/auth/signup",
            "/api/v1/auth/email-verifications",
            "/api/v1/auth/email-verifications/{verificationId}/resend",
            "/api/v1/auth/email-verifications/{verificationId}/confirm",
        )
    }

    @Test
    fun `permission definition과 position OpenAPI는 user JWT와 승인된 DTO만 노출한다`() {
        val positionCollection = "$.paths['/api/v1/companies/{companyId}/positions']"
        val positionItem = "$.paths['/api/v1/companies/{companyId}/positions/{positionId}']"
        val currentPermissions = "$.paths['/api/v1/companies/{companyId}/memberships/me'].get"

        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.paths['/api/v1/company-permission-definitions'].get.security[0].userAccessJwt").exists())
            .andExpect(jsonPath("$currentPermissions.security[0].userAccessJwt").exists())
            .andExpect(jsonPath("$currentPermissions.responses['200'].content['application/json']").exists())
            .andExpect(jsonPath("$positionCollection.get.security[0].userAccessJwt").exists())
            .andExpect(jsonPath("$positionCollection.post.security[0].userAccessJwt").exists())
            .andExpect(jsonPath("$positionItem.patch.security[0].userAccessJwt").exists())
            .andExpect(jsonPath("$positionItem.delete.security[0].userAccessJwt").exists())
            .andExpect(
                jsonPath("$.components.schemas.CompanyPermissionDefinitionResponse.required")
                    .value(hasItems("catalogVersion", "categories", "presets")),
            ).andExpect(
                jsonPath("$.components.schemas.CurrentCompanyPermissionResponse.required")
                    .value(hasItems("membershipId", "companyId", "permissionCodes")),
            ).andExpect(
                jsonPath("$.components.schemas.CompanyPositionResponse.required")
                    .value(hasItems("id", "name", "type", "system", "version", "createdAt", "updatedAt")),
            ).andExpect(jsonPath("$.components.schemas.CompanyPositionResponse.properties.companyId").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CompanyPositionResponse.properties.permissions").doesNotExist())
            .andExpect(jsonPath("$.components.schemas.CreateCompanyPositionRequest.properties.name.minLength").value(1))
            .andExpect(jsonPath("$.components.schemas.CreateCompanyPositionRequest.properties.name.maxLength").value(30))
            .andExpect(
                jsonPath("$.components.schemas.CreateCompanyPositionRequest.properties.name.description")
                    .value("trim 후 1~30자, 제어문자 금지, 대표자 예약"),
            ).andExpect(jsonPath("$.components.schemas.RenameCompanyPositionRequest.properties.name.minLength").value(1))
            .andExpect(jsonPath("$.components.schemas.RenameCompanyPositionRequest.properties.name.maxLength").value(30))
            .andExpect(jsonPath("$positionCollection.post.responses['400'].description").value(containsString("입력값 오류")))
            .andExpect(jsonPath("$positionCollection.post.responses['404'].description").value(containsString("회사")))
            .andExpect(jsonPath("$positionCollection.post.responses['409'].description").value(containsString("CP002")))
            .andExpect(jsonPath("$positionItem.patch.responses['400'].description").value(containsString("입력값 오류")))
            .andExpect(jsonPath("$positionItem.patch.responses['404'].description").value(containsString("CP001")))
            .andExpect(jsonPath("$positionItem.patch.responses['409'].description").value(containsString("CP002")))
            .andExpect(jsonPath("$positionItem.patch.responses['409'].description").value(containsString("CP003")))
            .andExpect(jsonPath("$positionItem.patch.responses['409'].description").value(containsString("CP005")))
            .andExpect(jsonPath("$positionItem.delete.responses['400'].description").value(containsString("입력값 오류")))
            .andExpect(jsonPath("$positionItem.delete.responses['404'].description").value(containsString("CP001")))
            .andExpect(jsonPath("$positionItem.delete.responses['409'].description").value(containsString("CP003")))
            .andExpect(jsonPath("$positionItem.delete.responses['409'].description").value(containsString("CP004")))
            .andExpect(jsonPath("$positionItem.delete.responses['409'].description").value(containsString("CP005")))
            .andExpect(
                jsonPath("$positionItem.delete.parameters[?(@.name == 'expectedVersion')].required")
                    .value(hasItem(true)),
            )
    }

    @Test
    fun `MAT-144는 membership과 approval mutation MVC endpoint를 노출하지 않는다`() {
        val mappedPaths =
            requestMappingHandlerMapping.handlerMethods.keys
                .flatMap { it.pathPatternsCondition?.patternValues.orEmpty() }

        assertThat(mappedPaths).doesNotContain(
            "/api/v1/companies/{companyId}/memberships",
            "/api/v1/companies/{companyId}/memberships/{membershipId}",
            "/api/v1/companies/{companyId}/membership-approvals",
            "/api/v1/companies/{companyId}/membership-approvals/{approvalId}",
        )
    }

    @DisplayName("OpenAPI customizer는 non-internal API에 Bearer 보안과 internal 오류 응답을 추가하지 않는다")
    @Test
    fun commonOperationCustomizer_nonInternalApi_doesNotAddInternalSecurity() {
        val operation = operationCustomizer.customize(Operation().responses(ApiResponses()), publicHandlerMethod())

        assertThat(operation.responses).containsKeys("400", "500")
        assertThat(operation.responses).doesNotContainKeys("401", "403")
        assertThat(operation.security).isNullOrEmpty()
    }

    @DisplayName("OpenAPI customizer는 AccountPrincipal handler에 user access JWT 보안을 적용한다")
    @Test
    fun commonOperationCustomizer_accountPrincipal_addsUserAccessJwtSecurity() {
        val operation = operationCustomizer.customize(Operation().responses(ApiResponses()), userHandlerMethod())

        assertThat(operation.responses).containsKeys("400", "401", "403", "500")
        assertThat(operation.security).hasSize(1)
        assertThat(operation.security.single()).containsKey("userAccessJwt")
    }

    private fun publicHandlerMethod(): HandlerMethod {
        val controller = PublicApiController()
        val method = PublicApiController::class.java.getDeclaredMethod("ping")

        return HandlerMethod(controller, method)
    }

    private fun userHandlerMethod(): HandlerMethod {
        val controller = UserApiController()
        val method = UserApiController::class.java.getDeclaredMethod("current", AccountPrincipal::class.java)

        return HandlerMethod(controller, method)
    }

    @RestController
    @RequestMapping("/api/public")
    private class PublicApiController {
        @GetMapping("/ping")
        fun ping(): String = "pong"
    }

    @RestController
    @RequestMapping("/api/user")
    private class UserApiController {
        @GetMapping("/current")
        fun current(principal: AccountPrincipal): Long = principal.accountId
    }
}
