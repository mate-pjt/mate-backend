package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustryProcessingFailureResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadFailuresResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadProcessingQueryUseCase
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessResult
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessingUseCase
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@WebMvcTest(IndustrySourcePayloadProcessingController::class)
@Import(SecurityConfig::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=synthetic-internal-token", "mate.internal-api.token-required=true"])
class IndustrySourcePayloadProcessingSecurityTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var query: IndustrySourcePayloadProcessingQueryUseCase

    @MockitoBean private lateinit var recovery: IndustrySourcePayloadReprocessingUseCase

    private val mapper = JsonMapper.builder().build()

    @Test
    fun authenticatedReprocess_preservesCommandAndNewOrDuplicateAttemptResponse() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val command = IndustrySourcePayloadReprocessCommand(17, key, 90)

        for (duplicate in listOf(false, true)) {
            val state = if (duplicate) "PROCESSING" else "RECEIVED"
            Mockito
                .doReturn(IndustrySourcePayloadReprocessResult(17, 91, 90, key, duplicate, state))
                .`when`(recovery)
                .reprocess(command)
            val body =
                mvc
                    .perform(
                        post("$BASE/17/processing-attempts")
                            .header("Authorization", "Bearer synthetic-internal-token")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""{"reprocessKey":"$key","expectedProcessingJobId":90}"""),
                    ).andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString

            assertThat(mapper.readTree(body)).isEqualTo(
                mapper.readTree(
                    """{"isSuccess":true,"data":{"sourcePayloadId":17,"processingJobId":91,"priorProcessingJobId":90,
                    "reprocessKey":"$key","duplicate":$duplicate,"status":"$state"}}""",
                ),
            )
            assertThat(body).doesNotContain("payloadJson", "requestParams", "processingToken", "errorMessage", "synthetic-internal-token")
        }

        Mockito.verify(recovery, Mockito.times(2)).reprocess(command)
        verifyNoInteractions(query)
    }

    @Test
    fun authenticatedFailures_forwardsCursorAndSizeAndPreservesOnlyFailureLocations() {
        Mockito
            .doReturn(
                IndustrySourcePayloadFailuresResult(
                    listOf(
                        IndustryProcessingFailureResult(51, 2, null, "ITEM", "MISSING_INDUSTRY_CODE", "indstrytyCd"),
                        IndustryProcessingFailureResult(52, 4, 3, "RELATION", "MISSING_RELATION_NAME", null),
                    ),
                    52,
                ),
            ).`when`(query)
            .failures(17, 90, 40, 2)
        val body =
            mvc
                .perform(
                    get("$BASE/17/processing-attempts/90/failures")
                        .header("Authorization", "Bearer synthetic-internal-token")
                        .param("afterFailureId", "40")
                        .param("size", "2"),
                ).andExpect(status().isOk)
                .andReturn()
                .response.contentAsString

        assertThat(mapper.readTree(body)).isEqualTo(
            mapper.readTree(
                """{"isSuccess":true,"data":{"items":[
                {"failureId":51,"itemIndex":2,"groupIndex":null,"scope":"ITEM","errorCode":"MISSING_INDUSTRY_CODE","errorField":"indstrytyCd"},
                {"failureId":52,"itemIndex":4,"groupIndex":3,"scope":"RELATION","errorCode":"MISSING_RELATION_NAME","errorField":null}
                ],"nextCursor":52}}""",
            ),
        )
        assertThat(body).doesNotContain("payloadJson", "requestParams", "processingToken", "errorMessage", "synthetic-internal-token")
        Mockito.verify(query).failures(17, 90, 40, 2)
        verifyNoInteractions(recovery)
    }

    @Test
    fun authenticatedFailures_defaultsToFirstFiftyAndKeepsNullNextCursorForEmptyResult() {
        Mockito
            .doReturn(IndustrySourcePayloadFailuresResult(emptyList(), null))
            .`when`(query)
            .failures(17, 90, null, 50)
        val body =
            mvc
                .perform(
                    get("$BASE/17/processing-attempts/90/failures")
                        .header("Authorization", "Bearer synthetic-internal-token"),
                ).andExpect(status().isOk)
                .andReturn()
                .response.contentAsString

        assertThat(mapper.readTree(body)).isEqualTo(
            mapper.readTree("""{"isSuccess":true,"data":{"items":[],"nextCursor":null}}"""),
        )
        Mockito.verify(query).failures(17, 90, null, 50)
        verifyNoInteractions(recovery)
    }

    @Test fun allRoutesRejectMissingWrongAndUserTokens() {
        for (token in listOf(null, "wrong-token", "eyJhbGciOiJIUzI1NiJ9.synthetic-user-jwt")) {
            val requests =
                listOf(
                    get("$BASE/1"),
                    get("$BASE/1/processing-attempts/1/failures"),
                    post(
                        "$BASE/1/processing-attempts",
                    ).contentType(
                        MediaType.APPLICATION_JSON,
                    ).content("""{"reprocessKey":"00000000-0000-0000-0000-000000000001","expectedProcessingJobId":1}"""),
                )
            requests.forEach { request ->
                token?.let { request.header("Authorization", "Bearer $it") }
                val body =
                    mvc
                        .perform(request)
                        .andExpect(status().isUnauthorized)
                        .andReturn()
                        .response.contentAsString
                assertThat(body).doesNotContain("synthetic-internal-token", "wrong-token", "synthetic-user-jwt")
            }
        }
        verifyNoInteractions(query, recovery)
    }

    @Test fun reprocessRejectsUnknownFieldsAndCoercionWithoutCallingUseCase() {
        val bodies =
            listOf(
                """{"reprocessKey":"00000000-0000-0000-0000-000000000001","expectedProcessingJobId":1,"raw":"SYNTHETIC_PRIVATE_MARKER"}""",
                """{"reprocessKey":"00000000-0000-0000-0000-000000000001","expectedProcessingJobId":"1"}""",
                """{"reprocessKey":"bad","expectedProcessingJobId":1}""",
            )
        bodies.forEach { body ->
            val response =
                mvc
                    .perform(
                        post("$BASE/1/processing-attempts")
                            .header("Authorization", "Bearer synthetic-internal-token")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body),
                    ).andExpect(status().isBadRequest)
                    .andReturn()
                    .response.contentAsString
            assertThat(response).doesNotContain("SYNTHETIC_PRIVATE_MARKER", "synthetic-internal-token")
        }
        verifyNoInteractions(query, recovery)
    }

    @Test fun validationRevisionForwardsExactLongAndRejectsCoercionBeforeUseCase() {
        for (revision in listOf(0L, Long.MAX_VALUE)) {
            Mockito
                .doReturn(IndustrySourcePayloadFailuresResult(emptyList(), null))
                .`when`(query)
                .failures(17, 90, null, 50, revision)
            mvc
                .perform(
                    get("$BASE/17/processing-attempts/90/failures")
                        .header("Authorization", "Bearer synthetic-internal-token")
                        .param("validationRevision", revision.toString()),
                ).andExpect(status().isOk)
            Mockito.verify(query).failures(17, 90, null, 50, revision)
        }
        Mockito.clearInvocations(query)
        for (invalid in listOf("", "-1", "+1", "1.0", "true", "1e2", "9223372036854775808", " 1", "١")) {
            val response =
                mvc
                    .perform(
                        get("$BASE/17/processing-attempts/90/failures")
                            .header("Authorization", "Bearer synthetic-internal-token")
                            .param("validationRevision", invalid),
                    ).andExpect(status().isBadRequest)
                    .andReturn()
                    .response
            assertThat(mapper.readTree(response.contentAsString).path("code").stringValue()).isEqualTo("I004")
        }
        verifyNoInteractions(query, recovery)
    }

    private companion object {
        const val BASE = "/internal/v1/nara/industry-master/source-payloads"
    }
}
