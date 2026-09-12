package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchPort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.bean.override.mockito.MockitoBean
import tools.jackson.databind.JsonNode
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 명시 opt-in에서만 실제 Python client와 localhost Spring HTTP/DB를 연결한다. Airflow/원천 HTTP는 실행하지 않는다. */
@EnabledIfEnvironmentVariable(named = "MATE_BOUND_HTTP_CONTRACT_ENABLED", matches = "true")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "server.address=127.0.0.1",
        "mate.nara.range-collection.enabled=true",
        "mate.nara.range-collection.dispatch-enabled=false",
        "mate.internal-api.ingestion-token=mat225-local-http-test-only",
        "mate.internal-api.token-required=true",
    ],
)
class NaraRangeBoundHttpContractIntegrationTest : NaraRangeBoundJobIntegrationSupport() {
    @LocalServerPort private var port: Int = 0

    @MockitoBean private lateinit var rangeDispatch: NaraRangeDispatchPort

    @Test
    @Timeout(value = 8, unit = TimeUnit.MINUTES)
    @DisplayName("Python 생산 client의 실제 HTTP claim부터 완료 및 권한 거절까지 DB 결과와 일치한다")
    fun lifecycle_actualPythonHttp_preservesBindingAndTerminal() {
        // opt-in 설정이 잘못되면 skip으로 숨기지 않고 서버 호출 전에 실패한다.
        val runtime = runtime()
        val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(8)
        val prepared = prepared()
        assertThat(count("nara_collection_runs")).isZero()
        val claimed = phase(runtime, deadline, "claim", prepared)
        requireFact(claimed, "claimReplayEqual", true)
        requireFact(claimed, "currentValidity", "VALID")
        val runId = claimed.path("runId").longValue()
        assertThat(count("nara_range_collection_attempts")).isEqualTo(1)
        assertThat(count("nara_collection_runs")).isEqualTo(1)
        assertThat(count("nara_collection_coverage_plans")).isEqualTo(1)
        assertThat(attempt(prepared.attemptId)["collection_run_id"]).isEqualTo(runId)
        val initialClaim = attempt(prepared.attemptId)

        clock.current.set(now.plusSeconds(30))
        val renewed = phase(runtime, deadline, "renew", prepared)
        requireFact(renewed, "renewalSequence", "1")
        requireFact(renewed, "renewalReplay", false)
        requireFact(renewed, "currentValidity", "VALID")
        val afterRenewal = attempt(prepared.attemptId)
        assertThat(afterRenewal["lease_expires_at"]).isEqualTo(initialClaim["lease_expires_at"])
        assertThat(afterRenewal["processing_deadline_at"]).isEqualTo(initialClaim["processing_deadline_at"])
        assertThat(afterRenewal["renewal_sequence"]).isEqualTo(1L)
        assertThat(
            jdbc.queryForObject(
                "SELECT current_lease_expires_at > lease_expires_at FROM nara_range_collection_attempts WHERE id=?",
                Boolean::class.java,
                prepared.attemptId,
            ),
        ).isTrue()

        val ingested = phase(runtime, deadline, "ingest", prepared)
        requireFact(ingested, "accepted", true)
        requireFact(ingested, "duplicate", true)
        requireFact(ingested, "acceptedPageCount", 1)
        assertThat(count("bid_notice_source_payloads")).isEqualTo(1)
        assertThat(count("nara_source_payload_processing_jobs")).isEqualTo(1)
        assertThat(count("nara_collection_coverage_pages")).isEqualTo(1)
        val jobId = jdbc.queryForObject("SELECT id FROM nara_source_payload_processing_jobs", Long::class.java)!!
        assertThat(jobState(jobId)["status"]).isEqualTo("RECEIVED")
        val jobClaim = claimService.claim(jobId)!!
        assertThat(finalizer.finalize(jobClaim, handler.prepare(jobClaim))).isTrue()
        assertThat(jobState(jobId)["status"]).isEqualTo("PROCESSED")

        val finished = phase(runtime, deadline, "finish", prepared)
        requireFact(finished, "readinessStatus", "VERIFIED")
        requireFact(finished, "targetStatus", "SUCCEEDED")
        requireFact(finished, "terminalReplay", true)
        requireFact(finished, "terminalAcknowledged", true)
        assertThat(count("nara_range_attempt_terminals")).isEqualTo(1)
        assertThat(count("nara_collection_coverage_verifications")).isEqualTo(1)
        assertThat(count("nara_range_collection_policy_events")).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT status FROM nara_collection_runs WHERE id=?", String::class.java, runId))
            .isEqualTo("COMPLETED")
        assertThat(
            jdbc.queryForObject("SELECT status FROM nara_range_collection_targets WHERE id=?", String::class.java, prepared.targetId),
        ).isEqualTo("SUCCEEDED")
        assertThat(
            jdbc.queryForList(
                "SELECT reservation_status FROM nara_range_collection_target_groups WHERE target_id=?",
                String::class.java,
                prepared.targetId,
            ),
        ).containsExactly("RELEASED")

        // 별도 유효 처리권을 만든 뒤 거절 요청 자체가 새 원문·작업·lease·결과를 만들지 않았는지 대조한다.
        val negative = prepared()
        phase(runtime, deadline, "claim", negative)
        val beforeReject = databaseSnapshot()
        val rejected = phase(runtime, deadline, "reject", negative)
        requireFact(rejected, "authStatus", 401)
        requireFact(rejected, "claimStatus", 409)
        requireFact(rejected, "claimCode", "NRC011")
        requireFact(rejected, "ownerStatus", 409)
        requireFact(rejected, "ownerCode", "NRC015")
        assertThat(databaseSnapshot()).isEqualTo(beforeReject)
        verifyNoInteractions(rangeDispatch)
    }

    private fun prepared(): NaraRangeAttemptResult {
        val selection = NaraRangeSelection(now.minusSeconds(3600), now.minusSeconds(1800), setOf(group))
        val previewed = preview.preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.FORCE, 100))
        val request =
            create.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    NaraRangeRequestMode.FORCE,
                    100,
                    "localhost HTTP contract fixture",
                    true,
                    NaraRangePreviewConfirmation(previewed.previewedAt, previewed.plan.stateFingerprint),
                    "http-contract-test",
                ),
            )
        val target =
            query
                .find(NaraRangeDetailQuery(request.requestId))
                .targets.items
                .single()
        return prepare.prepare(NaraRangeAttemptPrepareCommand(target.targetId))
    }

    private fun attempt(id: Long): Map<String, Any?> =
        jdbc.queryForMap(
            """
            SELECT collection_run_id,lease_expires_at,current_lease_expires_at,processing_deadline_at,renewal_sequence
            FROM nara_range_collection_attempts WHERE id=?
            """.trimIndent(),
            id,
        )

    private fun databaseSnapshot(): Map<String, List<Map<String, Any?>>> =
        mapOf(
            "nara_collection_runs" to "id,status",
            "nara_range_collection_attempts" to
                "id,target_id,collection_run_id,status,claim_key,claim_generation,current_lease_expires_at,renewal_sequence",
            "bid_notice_source_payloads" to "id,processing_job_id,item_count",
            "nara_source_payload_processing_jobs" to "id,status,processing_token,processing_attempt_count,item_count",
            "nara_collection_coverage_pages" to "processing_job_id,source_payload_id,collection_run_id,request_page,payload_fingerprint",
            "nara_range_attempt_terminals" to "attempt_id,collection_run_id,outcome,terminal_at,target_status",
            "nara_range_collection_policy_events" to "event_id,policy_sequence,event_type,confirmed_at",
        ).mapValues { (table, columns) -> jdbc.queryForList("SELECT $columns FROM $table ORDER BY 1") }

    private data class ProbeRuntime(
        val python: Path,
        val script: Path,
        val pythonPath: String,
    )

    private fun runtime(): ProbeRuntime {
        fun configured(name: String): String =
            System.getenv(name)?.takeIf { it.isNotBlank() } ?: throw AssertionError("Missing opt-in setting: $name")
        val python = Path.of(configured("MATE_BOUND_HTTP_PYTHON")).toRealPath()
        val script = Path.of(configured("MATE_BOUND_HTTP_PROBE")).toRealPath()
        check(Files.isExecutable(python) && Files.isRegularFile(script)) { "Invalid opt-in Python/probe paths" }
        val pythonPath = configured("MATE_BOUND_HTTP_PYTHONPATH")
        check(pythonPath.split(':').all { it.isNotBlank() && Files.isDirectory(Path.of(it)) }) { "Invalid opt-in module paths" }
        return ProbeRuntime(python, script, pythonPath)
    }

    private fun phase(
        runtime: ProbeRuntime,
        deadline: Long,
        name: String,
        prepared: NaraRangeAttemptResult,
    ): JsonNode {
        val remaining = minOf(TimeUnit.SECONDS.toNanos(90), deadline - System.nanoTime())
        check(remaining > 0) { "Local HTTP contract deadline exceeded" }
        val identity =
            mapOf(
                "requestId" to prepared.requestId.toString(),
                "targetId" to prepared.targetId.toString(),
                "attemptId" to prepared.attemptId.toString(),
            )
        val input =
            json.writeValueAsBytes(
                mapOf(
                    "protocolVersion" to 1,
                    "phase" to name,
                    "baseUrl" to "http://127.0.0.1:$port",
                    "authToken" to "mat225-local-http-test-only",
                    "identity" to identity,
                    "dagRunId" to prepared.dagRunId,
                ),
            )
        check(input.size <= 16384) { "Probe input limit exceeded" }
        val builder = ProcessBuilder(runtime.python.toString(), runtime.script.toString())
        builder.environment().clear()
        builder.environment().putAll(
            mapOf(
                "PYTHONPATH" to runtime.pythonPath,
                "PYTHONIOENCODING" to "utf-8",
                "PYTHONDONTWRITEBYTECODE" to "1",
                "NO_PROXY" to "127.0.0.1,localhost",
            ),
        )
        val process = builder.start()
        val readers = Executors.newFixedThreadPool(2) { task -> Thread(task, "bound-http-probe-output").apply { isDaemon = true } }
        val totalBytes = AtomicInteger()
        try {
            val stdout = readers.submit(Callable { boundedRead(process.inputStream, totalBytes, process) })
            val stderr = readers.submit(Callable { boundedRead(process.errorStream, totalBytes, process) })
            process.outputStream.use { it.write(input) }
            check(process.waitFor(remaining, TimeUnit.NANOSECONDS)) { "Local HTTP probe timed out: $name" }
            // stderr/HTTP 오류 body는 assertion에 붙이지 않는다. phase와 고정 실패 사유만 보고한다.
            check(process.exitValue() == 0) { "Local HTTP probe failed: $name" }
            val output = stdout.get(2, TimeUnit.SECONDS)
            check(stderr.get(2, TimeUnit.SECONDS).isEmpty()) { "Local HTTP probe produced diagnostic output: $name" }
            val result =
                try {
                    json.readTree(output)
                } catch (_: Exception) {
                    throw AssertionError("Invalid local HTTP probe JSON: $name")
                }
            check(result.path("version").asInt() == 1 && result.path("phase").asString() == name && result.path("ok").asBoolean()) {
                "Invalid local HTTP probe envelope: $name"
            }
            check(identity.all { (key, value) -> result.path("ids").path(key).asString() == value }) { "Probe identity mismatch: $name" }
            check(result.path("runId").isIntegralNumber && result.path("runId").longValue() > 0) { "Probe run identity missing: $name" }
            check(result.path("generation").asString() == "1") { "Probe generation mismatch: $name" }
            return result
        } finally {
            // 자신이 시작한 Python과 그 자식만 정리한다. 공용 Gradle/DB나 다른 작업은 건드리지 않는다.
            process.descendants().use { children -> children.forEach { if (it.isAlive) it.destroyForcibly() } }
            if (process.isAlive) process.destroyForcibly()
            process.inputStream.close()
            process.errorStream.close()
            readers.shutdownNow()
        }
    }

    private fun boundedRead(
        stream: InputStream,
        total: AtomicInteger,
        process: Process,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) return output.toByteArray()
            if (total.addAndGet(count) > 65536) {
                process.destroyForcibly()
                throw AssertionError("Local HTTP probe output limit exceeded")
            }
            output.write(buffer, 0, count)
        }
    }

    private fun requireFact(
        result: JsonNode,
        field: String,
        expected: Any,
    ) {
        val actual = result.path("facts").path(field)
        val matches =
            when (expected) {
                is Boolean -> actual.isBoolean && actual.asBoolean() == expected
                is Int -> actual.isIntegralNumber && actual.asInt() == expected
                is String -> actual.isString && actual.asString() == expected
                else -> false
            }
        check(matches) { "Local HTTP probe fact mismatch: $field" }
    }
}
