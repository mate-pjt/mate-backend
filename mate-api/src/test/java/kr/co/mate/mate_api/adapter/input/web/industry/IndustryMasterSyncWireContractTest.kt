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

    @Test fun actualPartialHttpSerializationMatchesMat267Fixture(output: CapturedOutput) {
        val cases = mapper.createArrayNode()
        val base = "/internal/v1/nara/industry-master/sync-runs"
        val rawBase = "/internal/v1/nara/industry-master/source-payloads"

        fun exchange(
            id: String,
            method: String,
            path: String,
            body: JsonNode? = null,
            expectedStatus: Int = 200,
            authenticated: Boolean = true,
        ): JsonNode {
            val builder = request(HttpMethod.valueOf(method), path)
            if (authenticated) builder.header("Authorization", "Bearer synthetic-wire-internal-token")
            if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(body.toString())
            val response = mvc.perform(builder).andReturn().response
            assertThat(response.status).describedAs(id).isEqualTo(expectedStatus)
            val envelope = mapper.readTree(response.contentAsString)
            val data = envelope.path("data")
            if (data.has("runStatus")) assertThat(data.has("acceptedRelationPairCount")).describedAs(id).isTrue()
            assertThat(response.contentAsString).doesNotContain("payloadJson", "processingToken", "synthetic-wire-internal-token")
            val entry =
                mapper
                    .createObjectNode()
                    .put("id", id)
                    .put("evidence", "actual_backend_http")
                    .put("method", method)
                    .put("path", path)
                    .put("auth", if (authenticated) "internal" else "none")
            entry.set("requestJson", body ?: mapper.nullNode())
            val result = mapper.createObjectNode().put("httpStatus", response.status)
            result.set("envelope", envelope)
            entry.set("response", result)
            cases.add(entry)
            return data
        }

        fun register(key: String): Long =
            exchange(
                "${key}_register",
                "POST",
                base,
                mapper.readTree(
                    """{"producerRunKey":"synthetic-mat267-$key","scope":"FULL","firstPageNo":1,"numOfRows":1,
                "source":"NARA","operation":"getIndstrytyBaseLawrgltInfoList","requestParams":{"type":"json"}}""",
                ),
            ).path("syncRunId")
                .longValue()

        fun finish(
            id: String,
            run: Long,
            revision: Long = runs.get(run).runRevision,
        ): JsonNode = exchange(id, "POST", "$base/$run/completion", mapper.readTree("""{"expectedRunRevision":$revision}"""))

        fun ingestBody(
            command: kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand,
        ): JsonNode {
            val node =
                mapper
                    .createObjectNode()
                    .put("source", command.source)
                    .put("operation", command.operation)
                    .put("requestKey", command.requestKey)
                    .put("fetchedAt", command.fetchedAt.toString())
                    .put("syncRunId", command.syncRunId!!)
                    .put("pageNo", command.pageNo!!)
            node.set("requestParams", command.requestParams)
            node.set("payloadJson", command.payloadJson)
            return node
        }
        val full = register("full")
        val initial = exchange("v3_initial", "GET", "$base/$full")
        process(
            page(
                full,
                total = 1,
                rows = 1,
                items =
                    """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B]"}]""",
            ),
        )
        assertThat(finish("v3_full", full).path("acceptedRelationPairCount").intValue()).isEqualTo(1)
        val zero = register("zero")
        process(page(zero, total = 1, rows = 1, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        val zeroResult = finish("v3_zero_relation_full", zero)
        assertThat(zeroResult.path("acceptedRelationPairCount").intValue()).isZero()
        assertThat(zeroResult.path("deactivatedRelationCount").intValue()).isEqualTo(1)
        val pending = register("pending")
        ingest.ingest(page(pending, total = 1, rows = 1, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        finish("v3_pending", pending)
        val basic = register("basic")
        process(page(basic, total = 1, rows = 1, items = """[{"indstrytyCd":"M260A"}]"""))
        assertThat(finish("v3_basic_blocked", basic).path("acceptedRelationPairCount").isNull).isTrue()

        val partialRun = register("partial")
        val partialRequest =
            page(
                partialRun,
                total = 1,
                rows = 1,
                items =
                    """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B],[2^M260A^A^M260X^]"}]""",
            )
        val receipt = exchange("partial_ingest", "POST", "$rawBase/ingest", ingestBody(partialRequest))
        val raw = receipt.path("sourcePayloadId").longValue()
        val job = receipt.path("processingJobId").longValue()
        coordinator.process(job)
        val partial = finish("v3_partial", partialRun)
        assertThat(partial.path("runStatus").stringValue()).isEqualTo("PARTIALLY_APPLIED")
        assertThat(partial.path("acceptedRelationPairCount").intValue()).isEqualTo(1)
        assertThat(exchange("partial_get", "GET", "$base/$partialRun")).isEqualTo(partial)
        assertThat(finish("partial_replay", partialRun, 0)).isEqualTo(partial)
        exchange("partial_duplicate_ingest", "POST", "$rawBase/ingest", ingestBody(partialRequest))
        val failuresPath = "$rawBase/$raw/processing-attempts/$job/failures"
        exchange("worker_failures", "GET", failuresPath)
        exchange("validation_failures", "GET", "$failuresPath?validationRevision=${partial.path("runRevision").longValue()}")
        exchange("wrong_validation_revision", "GET", "$failuresPath?validationRevision=0", expectedStatus = 409)
        exchange("invalid_validation_revision", "GET", "$failuresPath?validationRevision=true", expectedStatus = 400)
        exchange("failure_size_limit", "GET", "$failuresPath?validationRevision=8&size=201", expectedStatus = 400)
        exchange("invalid_failure_cursor", "GET", "$failuresPath?validationRevision=8&afterFailureId=0", expectedStatus = 400)
        exchange(
            "validation_requires_internal_auth",
            "GET",
            "$failuresPath?validationRevision=8",
            expectedStatus = 401,
            authenticated = false,
        )

        val unchanged = register("unchanged")
        process(
            page(
                unchanged,
                total = 1,
                rows = 1,
                items =
                    partialRequest.payloadJson
                        .path("response")
                        .path("body")
                        .path("items")
                        .toString(),
            ),
        )
        val unchangedResult = finish("v3_unchanged_partial", unchanged)
        assertThat(unchangedResult.path("runStatus").stringValue()).isEqualTo("PARTIALLY_APPLIED")
        assertThat(unchangedResult.path("addedRelationCount").intValue()).isZero()
        val blocked = register("relations_blocked")
        process(
            page(
                blocked,
                total = 1,
                rows = 1,
                items =
                    """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260X^]"}]""",
            ),
        )
        val blockedResult = finish("v3_zero_accepted_blocked", blocked)
        assertThat(blockedResult.path("acceptedRelationPairCount").intValue()).isZero()
        assertThat(finish("blocked_revision_replay", blocked)).isEqualTo(blockedResult)

        val conflict = register("conflict")
        val first =
            process(
                page(
                    conflict,
                    total = 2,
                    rows = 1,
                    items =
                        """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[9^M260A^A^M260B^B],[8^M260A^A^M260B^B],[7^M260A^A^M260C^C]"}]""",
                ),
            )
        val second =
            process(
                page(
                    conflict,
                    number = 2,
                    total = 2,
                    rows = 1,
                    items =
                        """[{"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[1^M260A^Different^M260B^B]"}]""",
                ),
            )
        val conflictResult = finish("all_workers_processed_cross_page_conflict", conflict)
        assertThat(conflictResult.path("processedPayloadCount").intValue()).isEqualTo(2)
        assertThat(conflictResult.path("partiallyProcessedPayloadCount").intValue()).isZero()
        assertThat(conflictResult.path("finalDeferredRelationItemCount").intValue()).isEqualTo(2)
        val firstJob = query.get(first).processingJobId
        val cursorPath = "$rawBase/$first/processing-attempts/$firstJob/failures?validationRevision=${conflictResult.path(
            "runRevision",
        ).longValue()}&size=1"
        val firstFailures = exchange("conflict_failures_first", "GET", cursorPath)
        exchange("conflict_failures_next", "GET", "$cursorPath&afterFailureId=${firstFailures.path("nextCursor").longValue()}")
        exchange(
            "foreign_job_failure_error",
            "GET",
            "$rawBase/$first/processing-attempts/${query.get(second).processingJobId}/failures?validationRevision=16",
            expectedStatus = 404,
        )
        val next = register("next_partial_baseline")
        assertThat(jdbc.queryForObject("SELECT previous_applied_run_id FROM industry_master_sync_runs WHERE id=?", Long::class.java, next))
            .isEqualTo(conflict)

        // 구 버전 검산을 합성 DB에 구성해 현재 serializer의 명시 null 호환을 검증한다.
        val legacyBlocked = register("legacy_blocked")
        val legacyRaw = process(page(legacyBlocked, total = 0, rows = 1, items = "[]"))
        jdbc.update(
            """UPDATE industry_master_sync_runs SET status='BLOCKED',validation_revision=?,
            parser_contract_version='industry-master-v2',manifest_digest=repeat('a',64),final_unresolved_item_count=0,
            final_deferred_relation_item_count=0,resolved_name_count=0,validated_at=now(),updated_at=now() WHERE id=?""",
            runs.get(legacyBlocked).runRevision,
            legacyBlocked,
        )
        val legacyBlockedResult = exchange("legacy_v2_blocked_null", "GET", "$base/$legacyBlocked")
        assertThat(legacyBlockedResult.path("acceptedRelationPairCount").isNull).isTrue()
        exchange(
            "legacy_v2_validation_query_error",
            "GET",
            "$rawBase/$legacyRaw/processing-attempts/${query.get(legacyRaw).processingJobId}/failures?validationRevision=8",
            expectedStatus = 400,
        )
        val legacyFull = register("legacy_full")
        process(
            page(
                legacyFull,
                total = 1,
                rows = 1,
                items =
                    """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B],[2^M260A^A^M260C^C]"}]""",
            ),
        )
        org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult {
            jdbc.update(
                """UPDATE industry_master_sync_runs SET status='APPLIED',validation_revision=?,
                parser_contract_version='industry-master-v2',manifest_digest=repeat('b',64),final_unresolved_item_count=0,
                final_deferred_relation_item_count=0,resolved_name_count=0,added_relation_count=0,updated_relation_count=0,
                deactivated_relation_count=0,validated_at=now(),applied_at=now(),updated_at=now() WHERE id=?""",
                runs.get(legacyFull).runRevision,
                legacyFull,
            )
            jdbc.update(
                "UPDATE industry_source_payloads SET published_processing_job_id=current_processing_job_id WHERE sync_run_id=?",
                legacyFull,
            )
        }
        val legacyFullResult = exchange("legacy_v2_applied_null", "GET", "$base/$legacyFull")
        assertThat(legacyFullResult.path("acceptedRelationPairCount").isNull).isTrue()
        assertThat(finish("legacy_v2_applied_replay", legacyFull, 0)).isEqualTo(legacyFullResult)
        val unlinked = process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]""", key = "synthetic-mat267-unlinked"))
        exchange(
            "unlinked_validation_query_error",
            "GET",
            "$rawBase/$unlinked/processing-attempts/${query.get(unlinked).processingJobId}/failures?validationRevision=8",
            expectedStatus = 400,
        )

        val compatibility = mapper.createArrayNode()
        listOf("INCOMPLETE" to initial, "BLOCKED" to legacyBlockedResult, "APPLIED" to legacyFullResult).forEach { (state, data) ->
            listOf(true, false).forEach { absent ->
                val copy = data.deepCopy() as tools.jackson.databind.node.ObjectNode
                if (absent) copy.remove("acceptedRelationPairCount") else copy.putNull("acceptedRelationPairCount")
                val sample =
                    mapper
                        .createObjectNode()
                        .put("id", "legacy_${state.lowercase()}_${if (absent) "absent" else "null"}")
                        .put("evidence", "derived_legacy_compatibility")
                        .put("consumerAccept", true)
                sample.set("data", copy)
                compatibility.add(sample)
            }
        }
        val rejections = mapper.createArrayNode()

        fun reject(
            id: String,
            field: String,
            value: JsonNode?,
        ) {
            val copy = partial.deepCopy() as tools.jackson.databind.node.ObjectNode
            if (value == null) copy.remove(field) else copy.set(field, value)
            val sample =
                mapper
                    .createObjectNode()
                    .put("id", id)
                    .put("evidence", "derived_invalid_consumer_input")
                    .put("consumerAccept", false)
                    .put("derivedFrom", "v3_partial")
            sample.set("data", copy)
            rejections.add(sample)
        }
        linkedMapOf(
            "accepted_absent" to null,
            "accepted_null" to mapper.nullNode(),
            "accepted_zero" to mapper.readTree("0"),
            "accepted_negative" to mapper.readTree("-1"),
            "accepted_boolean" to mapper.readTree("true"),
            "accepted_string" to mapper.readTree("\"1\""),
            "accepted_fraction" to mapper.readTree("1.5"),
        ).forEach { (id, value) -> reject(id, "acceptedRelationPairCount", value) }
        reject("partial_absence_deletion", "deactivatedRelationCount", mapper.readTree("1"))
        reject("partial_no_deferred_item", "finalDeferredRelationItemCount", mapper.readTree("0"))
        reject("partial_missing_page", "missingPageCount", mapper.readTree("1"))
        reject("partial_failed_page", "failedPayloadCount", mapper.readTree("1"))
        reject("partial_unknown_status", "runStatus", mapper.readTree("\"UNKNOWN\""))
        reject("partial_mismatched_publication", "relationPublicationStatus", mapper.readTree("\"COMMITTED\""))
        reject("partial_changes_exceed_accepted", "addedRelationCount", mapper.readTree("2"))
        val artifact =
            mapper
                .createObjectNode()
                .put("schemaVersion", 1)
                .put("syntheticDataOnly", true)
                .put("backendBaseCommit", "3362b72962a2d8757fafd7565aad48bc3cfcfee6")
                .put("verificationTest", "IndustryMasterSyncWireContractTest.actualPartialHttpSerializationMatchesMat267Fixture")
                .put(
                    "provenance",
                    "cases are actual MockMvc responses; compatibilityCases and rejectionCases are explicitly derived examples",
                )
        artifact.set("cases", cases)
        artifact.set("compatibilityCases", compatibility)
        artifact.set("rejectionCases", rejections)
        val generated =
            java.nio.file.Path
                .of("build/generated-fixtures/mat267-wire-contract.json")
        java.nio.file.Files
            .createDirectories(generated.parent)
        val serialized = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(artifact) + "\n"
        java.nio.file.Files
            .writeString(generated, serialized)
        val expected = requireNotNull(javaClass.getResourceAsStream("/industry-sync/mat267-wire-contract.json"))
        expected.use { assertThat(serialized).isEqualTo(it.readAllBytes().toString(Charsets.UTF_8)) }
        assertThat(output.all).doesNotContain("SYNTHETIC_PRIVATE_WIRE_RAW", "synthetic-wire-internal-token")
    }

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
            val expected = case.path("response").path("envelope").deepCopy() as tools.jackson.databind.node.ObjectNode
            val expectedData = expected.path("data")
            if (expectedData.has("runStatus")) {
                val counts = expectedData as tools.jackson.databind.node.ObjectNode
                if (counts.path("runStatus").stringValue() == "APPLIED") {
                    counts.put("acceptedRelationPairCount", 1)
                } else {
                    counts.putNull("acceptedRelationPairCount")
                }
            }
            assertThat(body).describedAs(id).isEqualTo(expected)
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
