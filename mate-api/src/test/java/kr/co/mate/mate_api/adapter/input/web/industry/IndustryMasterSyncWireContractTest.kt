package kr.co.mate.mate_api.adapter.input.web.industry

import kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.industry.sync.IndustryMasterSyncIntegrationFixture
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobClaimService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import tools.jackson.databind.JsonNode

@AutoConfigureMockMvc
@TestPropertySource(
    properties = ["mate.internal-api.ingestion-token=synthetic-wire-internal-token", "mate.internal-api.token-required=true"],
)
@ExtendWith(OutputCaptureExtension::class)
class IndustryMasterSyncWireContractTest : IndustryMasterSyncIntegrationFixture() {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var claim: NaraSourcePayloadJobClaimService

    @Autowired private lateinit var handler: IndustrySourcePayloadJobHandler

    @Test fun actualHttpSerializationMatchesSharedFixture(output: CapturedOutput) {
        val fixture = mapper.readTree(requireNotNull(javaClass.getResourceAsStream("/industry-sync/mat262-wire-contract.json")))
        val cases = fixture.path("cases").associateBy { it.path("id").stringValue() }
        val consumed = mutableSetOf<String>()

        fun exchange(id: String): JsonNode {
            val case = cases.getValue(id)
            val builder = request(HttpMethod.valueOf(case.path("method").stringValue()), case.path("path").stringValue())
            if (case.path("auth").stringValue() == "internal") builder.header("Authorization", "Bearer synthetic-wire-internal-token")
            if (!case
                    .path(
                        "requestJson",
                    ).isNull
            ) {
                builder.contentType(MediaType.APPLICATION_JSON).content(case.path("requestJson").toString())
            }
            val actual = mvc.perform(builder).andReturn().response
            assertThat(actual.status).describedAs(id).isEqualTo(case.path("response").path("httpStatus").intValue())
            val body = mapper.readTree(actual.contentAsString)
            assertThat(body).describedAs(id).isEqualTo(case.path("response").path("envelope"))
            assertThat(
                actual.contentAsString,
            ).doesNotContain("SYNTHETIC_PRIVATE_WIRE_RAW", "synthetic-wire-internal-token", "processingToken", "payloadJson")
            consumed += id
            return body.path("data")
        }
        exchange("register")
        exchange("initial_get")
        val first = exchange("page1_ingest")
        val selected = requireNotNull(claim.claim(first.path("processingJobId").longValue()))
        exchange("processing_get")
        exchange("processing_duplicate_ingest")
        exchange("payload_processing_get")
        assertThat(handler.finalize(selected, handler.prepare(selected))).isTrue()
        exchange("partial_get")
        exchange("partial_duplicate_ingest")
        exchange("payload_partial_get")
        val second = exchange("page2_ingest")
        coordinator.process(second.path("processingJobId").longValue())
        exchange("ready_get")
        exchange("stale_completion_error")
        exchange("completion")
        exchange("applied_get")
        exchange("completion_replay")
        exchange("committed_duplicate_ingest")
        exchange("unknown_completion_field_error")
        exchange("unauthorized_completion_error")
        exchange("page_content_conflict_error")
        assertThat(consumed).containsExactlyInAnyOrderElementsOf(cases.keys)
        assertThat(count("SELECT count(*) FROM industry_master_sync_runs WHERE status='APPLIED'")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations WHERE deleted_at IS NULL")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures")).isEqualTo(1)
        assertThat(output.all).doesNotContain("SYNTHETIC_PRIVATE_WIRE_RAW", "synthetic-wire-internal-token")
    }
}
