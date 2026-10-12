package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunRegistrationResult
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunUseCase
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito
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

@WebMvcTest(IndustryMasterSyncRunController::class)
@Import(SecurityConfig::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=synthetic-internal-token", "mate.internal-api.token-required=true"])
class IndustryMasterSyncRunControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var runs: IndustryMasterSyncRunUseCase

    @MockitoBean private lateinit var completion:
        kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionUseCase
    private val mapper = JsonMapper.builder().build()

    @Test fun registrationAndGetKeepAllNullableWireKeys() {
        Mockito.doReturn(IndustryMasterSyncRunRegistrationResult(1, "synthetic", null)).`when`(runs).register(
            kr.co.mate.mate_api.adapter.input.web.industry.request.IndustryMasterSyncRunRequest
                .fromJson(mapper.readTree(BODY))
                .toCommand(),
        )
        val registered =
            mapper.readTree(
                mvc
                    .perform(
                        post(BASE)
                            .header("Authorization", TOKEN)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(BODY),
                    ).andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString,
            )
        assertThat(registered.path("isSuccess").isBoolean).isTrue()
        assertThat(registered.path("isSuccess").booleanValue()).isTrue()
        assertThat(
            registered.path("data").properties().map {
                it.key
            },
        ).containsExactlyInAnyOrder("syncRunId", "producerRunKey", "previousAppliedRunId")
        assertThat(registered.path("data").path("previousAppliedRunId").isNull).isTrue()
        Mockito
            .doReturn(
                IndustryMasterSyncRunResult(
                    1,
                    "synthetic",
                    0,
                    "INCOMPLETE",
                    "WAITING_FOR_RUN",
                    null,
                    null,
                    0,
                    null,
                    0,
                    0,
                    0,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                ),
            ).`when`(runs)
            .get(1)
        val result =
            mapper
                .readTree(
                    mvc
                        .perform(get("$BASE/1").header("Authorization", TOKEN))
                        .andExpect(status().isOk)
                        .andReturn()
                        .response.contentAsString,
                ).path("data")
        assertThat(result.properties().map { it.key }).containsExactlyInAnyOrder(
            "syncRunId",
            "producerRunKey",
            "runRevision",
            "runStatus",
            "relationPublicationStatus",
            "totalCount",
            "expectedPageCount",
            "sourcePayloadCount",
            "missingPageCount",
            "pendingPayloadCount",
            "processedPayloadCount",
            "partiallyProcessedPayloadCount",
            "failedPayloadCount",
            "finalUnresolvedItemCount",
            "finalDeferredRelationItemCount",
            "resolvedNameCount",
            "addedRelationCount",
            "updatedRelationCount",
            "deactivatedRelationCount",
            "acceptedRelationPairCount",
        )
        assertThat(result.path("totalCount").isNull).isTrue()
        assertThat(result.path("missingPageCount").isNull).isTrue()
        assertThat(result.path("finalUnresolvedItemCount").isNull).isTrue()
        assertThat(result.path("acceptedRelationPairCount").isNull).isTrue()
        assertThat(result.path("sourcePayloadCount").intValue()).isZero()
    }

    @Test fun unknownKeysAndNumericCoercionsNeverReachUseCase() {
        listOf(
            BODY.replace("\"firstPageNo\":1", "\"firstPageNo\":\"1\""),
            BODY.replace("\"numOfRows\":2", "\"numOfRows\":true"),
            BODY.replace("\"numOfRows\":2", "\"numOfRows\":2.5"),
            BODY.dropLast(1) + ",\"raw\":\"SYNTHETIC_PRIVATE_MARKER\"}",
        ).forEach { body ->
            val result =
                mvc
                    .perform(post(BASE).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest)
                    .andReturn()
                    .response.contentAsString
            assertThat(result).doesNotContain("SYNTHETIC_PRIVATE_MARKER")
        }
        Mockito.verifyNoInteractions(runs)
    }

    @Test fun runRoutesRequireInternalToken() {
        for (token in listOf(null, "wrong", "eyJhbGciOiJIUzI1NiJ9.synthetic-user-jwt")) {
            listOf(
                get("$BASE/1"),
                post(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY),
                post("$BASE/1/completion").contentType(MediaType.APPLICATION_JSON).content("""{"expectedRunRevision":0}"""),
            ).forEach { request ->
                if (token != null) request.header("Authorization", "Bearer $token")
                mvc.perform(request).andExpect(status().isUnauthorized)
            }
        }
        Mockito.verifyNoInteractions(runs, completion)
    }

    @Test fun completionRejectsUnknownFieldsCoercionAndOverflow() {
        listOf(
            "{}",
            """{"expectedRunRevision":null}""",
            """{"expectedRunRevision":"1"}""",
            """{"expectedRunRevision":true}""",
            """{"expectedRunRevision":1.0}""",
            """{"expectedRunRevision":-1}""",
            """{"expectedRunRevision":9223372036854775808}""",
            """{"expectedRunRevision":0,"force":true}""",
        ).forEach { body ->
            mvc
                .perform(post("$BASE/1/completion").header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest)
        }
        Mockito.verifyNoInteractions(runs, completion)
    }

    private companion object {
        const val BASE = "/internal/v1/nara/industry-master/sync-runs"
        const val TOKEN = "Bearer synthetic-internal-token"
        const val BODY =
            """{"producerRunKey":"synthetic","scope":"FULL","firstPageNo":1,"numOfRows":2,"source":"NARA",""" +
                """"operation":"getIndstrytyBaseLawrgltInfoList","requestParams":{"type":"json"}}"""
    }
}
