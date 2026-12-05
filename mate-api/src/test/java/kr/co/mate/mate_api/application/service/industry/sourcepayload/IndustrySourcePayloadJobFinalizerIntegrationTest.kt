package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadProcessingQueryUseCase
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessingUseCase
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assertions.assertAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 업종 원문 테스트는 매번 TRUNCATE CASCADE로 DB를 비운다. 이 정리는 migration이 넣은 기준 데이터(A값 구성요소 정의 등)까지 지우고,
 * 끝난 INDUSTRY_MASTER Job은 trigger가 DELETE를 막아 다른 테스트의 DELETE 정리를 실패시킨다.
 * 그래서 Context 구성이 같은 다른 테스트와 DB를 나눠 쓰지 않도록 이 fixture만의 Context(=DB)를 쓴다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["mate.test.isolated-context=industry-source-payload"])
abstract class IndustrySourcePayloadIntegrationFixture {
    @Autowired protected lateinit var ingest: IndustrySourcePayloadIngestionUseCase

    @Autowired protected lateinit var query: IndustrySourcePayloadProcessingQueryUseCase

    @Autowired protected lateinit var reprocess: IndustrySourcePayloadReprocessingUseCase

    @Autowired protected lateinit var coordinator: NaraSourcePayloadJobCoordinator

    @Autowired protected lateinit var jdbc: JdbcTemplate

    @Autowired protected lateinit var transactions: PlatformTransactionManager

    @MockitoBean protected lateinit var dispatcher: NaraSourcePayloadJobDispatcher
    protected val mapper = JsonMapper.builder().build()

    @BeforeEach
    fun resetIndustryFixture() {
        jdbc.execute(
            "TRUNCATE TABLE industry_master_sync_runs,industry_source_payloads,nara_source_payload_processing_jobs RESTART IDENTITY CASCADE",
        )
    }

    protected fun command(
        items: String,
        key: String = UUID.randomUUID().toString(),
        fetchedAt: OffsetDateTime = OffsetDateTime.parse("2030-01-01T00:00:00Z"),
    ) = IndustrySourcePayloadIngestCommand(
        "NARA",
        "getIndstrytyBaseLawrgltInfoList",
        key,
        mapper.readTree("{}"),
        mapper.readTree("""{"response":{"header":{"resultCode":"00"},"body":{"items":$items}}}"""),
        fetchedAt,
    )

    protected fun process(command: IndustrySourcePayloadIngestCommand): Long {
        val receipt = ingest.ingest(command)
        coordinator.process(requireNotNull(receipt.processingJobId))
        return receipt.sourcePayloadId
    }

    protected fun count(
        sql: String,
        vararg args: Any,
    ): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!
}

@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension::class)
class IndustrySourcePayloadJobFinalizerIntegrationTest : IndustrySourcePayloadIntegrationFixture() {
    @Autowired private lateinit var jobs: kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort

    @Autowired private lateinit var handler:
        kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobHandler

    @Test
    fun mixedItems_saveValidBasicsAndPreserveFailurePositionsWithoutLiveRelations() {
        val id =
            process(
                command(
                    """[
            {"indstrytyCd":"M260A","indstrytyNm":"A"},
            {"indstrytyNm":"MISSING"},
            {"indstrytyCd":"M260B","indstrytyNm":"B","inclsnLcns":"[1^M260A^^M260B^B]"}
        ]""",
                ),
            )
        val result = query.get(id)
        assertThat(result.status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(result.itemCount).isEqualTo(3)
        assertThat(result.succeededItemCount).isEqualTo(1)
        assertThat(result.failedItemCount).isEqualTo(2)
        assertThat(result.savedMasterItemCount).isEqualTo(2)
        assertThat(result.deferredRelationItemCount).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industries WHERE code IN ('M260A','M260B')")).isEqualTo(2)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
        assertThat(query.failures(id, result.processingJobId, null, 50).items.map { it.itemIndex }).containsExactly(1, 2)
    }

    @Test
    fun allDeferred_withActualMasterWrites_isPartialWithZeroSucceeded() {
        val id = process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^]"}]"""))
        val result = query.get(id)
        assertThat(result.status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(result.succeededItemCount).isZero()
        assertThat(result.savedMasterItemCount).isEqualTo(1)
    }

    @Test
    fun newerSourceWinsAndReplayDoesNotAdvanceSourceTime() {
        process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"NEW"}]""", fetchedAt = OffsetDateTime.parse("2031-01-01T00:00:00Z")))
        val old = process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"OLD"}]"""))
        assertThat(jdbc.queryForObject("SELECT name FROM industries WHERE code='M260A'", String::class.java)).isEqualTo("NEW")
        assertThat(query.get(old).skippedStaleMasterCount).isEqualTo(1)
        assertThat(query.get(old).savedMasterItemCount).isZero()
    }

    @Test
    fun allDeferredDeletedMasterDoesNotBecomePartialWithoutUsableBasicEvidence() {
        process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        jdbc.update("UPDATE industries SET deleted_at=now() WHERE code='M260A'")
        val raw = process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260X^]"}]"""))
        val result = query.get(raw)
        assertThat(result.status).isEqualTo("FAILED")
        assertThat(result.savedMasterItemCount).isZero()
        assertThat(result.skippedDeletedMasterCount).isEqualTo(1)
        assertThat(result.skippedStaleMasterCount).isZero()
        assertThat(query.failures(raw, result.processingJobId, null, 50).items).hasSize(1)
    }

    @Test
    fun batchStructureFailure_hasNoInventedItemEvidence() {
        val id = process(command("null"))
        val result = query.get(id)
        assertThat(result.status).isEqualTo("FAILED")
        assertThat(result.resultCountsKnown).isFalse()
        assertThat(query.failures(id, result.processingJobId, null, 50).items).isEmpty()
    }

    @Test
    fun businessFailure_rollsBackWithoutDisclosingDetailsAndRetriesSameJob(output: org.springframework.boot.test.system.CapturedOutput) {
        val marker = "RAW_CODE_SENTINEL"
        val receipt =
            ingest.ingest(
                command(
                    """[{"indstrytyCd":"$marker","indstrytyNm":"SYNTHETIC_PRIVATE_BUSINESS_NAME",
                    "inclsnLcns":"[1^$marker^^M260S^S]"}]""",
                ),
            )
        val id = receipt.sourcePayloadId
        val jobId = requireNotNull(receipt.processingJobId)
        val before = jdbc.queryForMap("SELECT payload_json,fetched_at,request_key FROM industry_source_payloads WHERE id=?", id)
        assertThat(jdbc.update("UPDATE industry_categories SET deleted_at=now() WHERE code='ETC' AND deleted_at IS NULL")).isEqualTo(1)
        try {
            coordinator.process(jobId)
            val state = query.get(id)
            assertThat(state.status).isEqualTo("RETRY_WAIT")
            assertThat(state.processingJobId).isEqualTo(jobId)
            assertThat(state.resultCountsKnown).isFalse()
            assertThat(state.savedMasterItemCount).isNull()
            assertThat(state.succeededItemCount).isZero()
            assertThat(state.failedItemCount).isZero()
            assertThat(count("SELECT count(*) FROM industries WHERE code=?", marker)).isZero()
            assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures")).isZero()
            assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", id)).isEqualTo(1)
            val stored =
                jdbc.queryForObject(
                    "SELECT error_message FROM nara_source_payload_processing_jobs WHERE id=?",
                    String::class.java,
                    jobId,
                )
            assertAll(
                "업무 예외의 저장 오류와 로그 비노출은 각각 검사한다",
                {
                    assertThat(stored)
                        .describedAs("Job error_message")
                        .doesNotContain(marker, "SYNTHETIC_PRIVATE_BUSINESS_NAME")
                        .isEqualTo(IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE.message)
                },
                {
                    assertThat(output.all)
                        .describedAs("captured worker logs")
                        .doesNotContain(marker, "SYNTHETIC_PRIVATE_BUSINESS_NAME", "industryCode=", "categoryCode=")
                },
            )
        } finally {
            jdbc.update("UPDATE industry_categories SET deleted_at=NULL WHERE code='ETC'")
        }
        val dueAt =
            jdbc.queryForObject(
                "SELECT next_retry_at FROM nara_source_payload_processing_jobs WHERE id=?",
                OffsetDateTime::class.java,
                jobId,
            )!!
        val retry =
            requireNotNull(
                jobs.claim(
                    kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand(
                        jobId,
                        UUID.randomUUID(),
                        dueAt,
                        dueAt.minusMinutes(10),
                        3,
                    ),
                ),
            )
        assertThat(handler.finalize(retry, handler.prepare(retry))).isTrue()
        val completed = query.get(id)
        assertThat(completed.status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(completed.processingJobId).isEqualTo(jobId)
        assertThat(completed.savedMasterItemCount).isEqualTo(1)
        assertThat(completed.failedItemCount).isEqualTo(1)
        assertThat(retry.processingAttemptCount).isEqualTo(2)
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", id)).isEqualTo(1)
        assertThat(query.failures(id, jobId, null, 50).items).hasSize(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
        assertThat(
            jdbc.queryForMap("SELECT payload_json,fetched_at,request_key FROM industry_source_payloads WHERE id=?", id),
        ).isEqualTo(before)
        assertThat(output.all).doesNotContain(marker, "SYNTHETIC_PRIVATE_BUSINESS_NAME")
    }

    @Test
    fun databaseFailure_rollsBackAllDomainWritesAndUsesSameJobRetry(output: org.springframework.boot.test.system.CapturedOutput) {
        var failedPayloadId = 0L
        jdbc.execute(
            """CREATE FUNCTION reject_industry_failure_fixture() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN RAISE EXCEPTION 'SYNTHETIC_PRIVATE_DB_CAUSE'; END $$""",
        )
        jdbc.execute(
            """CREATE TRIGGER reject_industry_failure_fixture BEFORE INSERT ON industry_source_payload_item_failures
            FOR EACH ROW EXECUTE FUNCTION reject_industry_failure_fixture()""",
        )
        try {
            val id =
                process(
                    command(
                        """[{"indstrytyCd":"M260R","indstrytyNm":"SYNTHETIC_PRIVATE_RAW",
                "inclsnLcns":"[1^M260R^^M260S^S]"}]""",
                    ),
                )
            val state = query.get(id)
            failedPayloadId = id
            assertThat(state.status).isEqualTo("RETRY_WAIT")
            assertThat(state.resultCountsKnown).isFalse()
            assertThat(state.succeededItemCount).isZero()
            assertThat(state.failedItemCount).isZero()
            assertThat(count("SELECT count(*) FROM industries WHERE code='M260R'")).isZero()
            assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures")).isZero()
            assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", id)).isEqualTo(1)
            assertThat(
                jdbc.queryForObject(
                    "SELECT error_message FROM nara_source_payload_processing_jobs WHERE id=?",
                    String::class.java,
                    state.processingJobId,
                ),
            ).isEqualTo("INDUSTRY_PROCESSING_TECHNICAL_FAILURE")
            assertThat(output.all).doesNotContain("SYNTHETIC_PRIVATE_DB_CAUSE", "SYNTHETIC_PRIVATE_RAW")
        } finally {
            jdbc.execute("DROP TRIGGER reject_industry_failure_fixture ON industry_source_payload_item_failures")
            jdbc.execute("DROP FUNCTION reject_industry_failure_fixture()")
        }
        val failed = query.get(failedPayloadId)
        val before =
            jdbc.queryForMap(
                "SELECT payload_json,fetched_at,request_key FROM industry_source_payloads WHERE id=?",
                failedPayloadId,
            )
        val dueAt =
            jdbc.queryForObject(
                "SELECT next_retry_at FROM nara_source_payload_processing_jobs WHERE id=?",
                OffsetDateTime::class.java,
                failed.processingJobId,
            )!!
        val retry =
            requireNotNull(
                jobs.claim(
                    kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand(
                        failed.processingJobId,
                        UUID.randomUUID(),
                        dueAt,
                        dueAt.minusMinutes(10),
                        3,
                    ),
                ),
            )
        assertThat(handler.finalize(retry, handler.prepare(retry))).isTrue()
        val completed = query.get(failedPayloadId)
        assertThat(completed.status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(completed.processingJobId).isEqualTo(failed.processingJobId)
        assertThat(completed.savedMasterItemCount).isEqualTo(1)
        assertThat(completed.failedItemCount).isEqualTo(1)
        assertThat(retry.processingAttemptCount).isEqualTo(2)
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", failedPayloadId)).isEqualTo(1)
        assertThat(query.failures(failedPayloadId, failed.processingJobId, null, 50).items).hasSize(1)
        assertThat(
            jdbc.queryForMap("SELECT payload_json,fetched_at,request_key FROM industry_source_payloads WHERE id=?", failedPayloadId),
        ).isEqualTo(before)
        assertThat(output.all).doesNotContain("SYNTHETIC_PRIVATE_DB_CAUSE", "SYNTHETIC_PRIVATE_RAW")
    }
}
