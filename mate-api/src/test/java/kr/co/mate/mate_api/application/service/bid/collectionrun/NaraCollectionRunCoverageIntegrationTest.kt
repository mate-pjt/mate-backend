package kr.co.mate.mate_api.application.service.bid.collectionrun

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageCheck
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageReason
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NaraCollectionRunCoverageIntegrationTest {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    @Autowired private lateinit var create: NaraCollectionRunCreateUseCase

    @Autowired private lateinit var ingest: BidNoticeListSourcePayloadIngestionUseCase

    @Autowired private lateinit var readiness: NaraCollectionRunOperationReadinessUseCase

    @Autowired private lateinit var completion: NaraCollectionRunOperationCompleteUseCase

    @Autowired private lateinit var failure: NaraCollectionRunOperationFailureUseCase

    @Autowired private lateinit var worker: NaraSourcePayloadJobCoordinator

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @MockitoBean private lateinit var dispatcher: NaraSourcePayloadJobDispatcher
    private val json = JsonMapper.builder().build()
    private val start = OffsetDateTime.parse("2026-09-09T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroupCommand(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val plan = NaraCollectionCoveragePlanCommand(1, start, start.plusMinutes(30), 2, listOf(group))
    private val operation = NaraCollectionRunOperation.BID_NOTICE_LIST

    @BeforeEach fun clean() {
        jdbc.execute("TRUNCATE TABLE nara_collection_runs, nara_source_payload_processing_jobs, bid_notices RESTART IDENTITY CASCADE")
    }

    @Test fun `all six planned zero pages must normalize before complete and accepted plan is echoed`() {
        val all =
            NaraSourceOperation.entries.flatMap { source ->
                listOf(
                    NaraBidNoticeQueryType.REGISTERED_AT,
                    NaraBidNoticeQueryType.CHANGED_AT,
                ).map { NaraCollectionCoverageGroupCommand(source, it) }
            }
        val request = runCommand("six", plan.copy(expectedGroups = all))
        val run = create.create(request)
        assertThat(run.coveragePlan!!.expectedGroups.map { it.sourceOperation to it.queryType }).containsExactlyInAnyOrderElementsOf(
            all.map {
                it.sourceOperation to
                    it.queryType
            },
        )
        assertThat(create.create(request).coveragePlan).isEqualTo(run.coveragePlan)
        all.dropLast(1).forEachIndexed { i, g -> accept(run.collectionRunId, "six-$i", selected = g) }
        assertThat(snapshot(run.collectionRunId).coverage!!.reason).isEqualTo(NaraCollectionCoverageReason.MISSING_GROUP)
        assertThat(
            assertThrows<MateException> {
                complete(run.collectionRunId)
            }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.INCOMPLETE_EVIDENCE)
        accept(run.collectionRunId, "six-last", selected = all.last(), process = false)
        assertThat(snapshot(run.collectionRunId).coverage!!.queryProof).isEqualTo(NaraCollectionCoverageCheck.COMPLETE)
        assertThat(snapshot(run.collectionRunId).readyToComplete).isFalse()
        process("six-last")
        val done = complete(run.collectionRunId)
        assertThat(done.coverage!!.status).isEqualTo(NaraCollectionCoverageStatus.VERIFIED)
        assertThat(done.coverage.verifiedAt).isNotNull()
        assertThat(complete(run.collectionRunId).coverage!!.verifiedAt).isEqualTo(done.coverage.verifiedAt)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_verifications", Int::class.java)).isEqualTo(6)
    }

    @Test fun `same run key cannot change plan or remove strict coverage`() {
        create.create(runCommand("immutable"))
        assertThat(
            assertThrows<MateException> {
                create.create(runCommand("immutable", plan.copy(version = 2)))
            }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.INVALID_PLAN)
        listOf(
            runCommand("immutable", plan.copy(pageSize = 3)),
            runCommand("immutable", null),
            runCommand("immutable", plan.copy(expectedGroups = listOf(group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)))),
        ).forEach {
            assertThat(
                assertThrows<MateException> { create.create(it) }.errorCode,
            ).isEqualTo(NaraCollectionCoverageErrorCode.CONTRACT_CONFLICT)
        }
        create.create(runCommand("old", null))
        assertThat(
            assertThrows<MateException> {
                create.create(runCommand("old"))
            }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.CONTRACT_CONFLICT)
    }

    @Test fun `future strict window cannot prefetch zero evidence that would certify tomorrow`() {
        val tomorrow =
            OffsetDateTime
                .now()
                .plusDays(1)
                .withSecond(0)
                .withNano(0)
        val futurePlan = plan.copy(windowStart = tomorrow, windowEndExclusive = tomorrow.plusMinutes(30))
        val request = runCommand("future", futurePlan).copy(windowStart = tomorrow, windowEnd = tomorrow.plusMinutes(30).minusSeconds(1))
        assertThat(assertThrows<MateException> { create.create(request) }.errorCode).isEqualTo(NaraCollectionCoverageErrorCode.INVALID_PLAN)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM nara_collection_runs WHERE collection_run_key='future'", Int::class.java),
        ).isZero()
    }

    @Test fun `page replay preserves original raw and refuses changed payload or alternate key`() {
        val run = create.create(runCommand("page-conflict")).collectionRunId
        val command = sourceCommand(run, "page-conflict-1")
        val first = ingest.ingest(command)
        assertThat(ingest.ingest(command).duplicate).isTrue()
        assertThat(
            assertThrows<MateException> {
                ingest.ingest(command.copy(requestKey = "another-key"))
            }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.PAGE_CONFLICT)
        val changed = command.copy(payloadJson = json.readTree(payload(total = 1)))
        assertThat(
            assertThrows<MateException> { ingest.ingest(changed) }.errorCode,
        ).isEqualTo(NaraCollectionCoverageErrorCode.PAGE_CONFLICT)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_pages", Int::class.java)).isOne()
        assertThat(
            jdbc.queryForObject(
                "SELECT payload_json -> 'response' -> 'body' ->> 'totalCount' FROM bid_notice_source_payloads WHERE id=?",
                String::class.java,
                first.id,
            ),
        ).isEqualTo("0")
    }

    @Test fun `metadata mismatch is invalid and complete does not persist certification`() {
        val run = create.create(runCommand("invalid-page")).collectionRunId
        accept(run, "invalid-page", total = 1, items = "[]")
        assertThat(snapshot(run).coverage!!.status).isEqualTo(NaraCollectionCoverageStatus.INVALID)
        assertThat(assertThrows<MateException> { complete(run) }.errorCode).isEqualTo(NaraCollectionCoverageErrorCode.INVALID_EVIDENCE)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_verifications", Int::class.java)).isZero()
        assertThat(
            jdbc.queryForObject("SELECT status FROM nara_collection_run_operations WHERE collection_run_id=?", String::class.java, run),
        ).isEqualTo("PENDING")
    }

    @Test fun `complete page with actual partial normalization remains permanently invalid`() {
        val run = create.create(runCommand("partial-normalization")).collectionRunId
        val rows = "[${item("2026-09-09 09:10:00", "정상 행")}, {\"bidNtceNo\":\"MAT225-BAD\",\"bidNtceOrd\":\"00\",\"bsnsDivNm\":\"물품\"}]"
        accept(run, "partial-normalization", total = 2, items = rows)
        val result = snapshot(run)
        assertThat(result.coverage!!.queryProof).isEqualTo(NaraCollectionCoverageCheck.COMPLETE)
        assertThat(result.partiallyProcessedPayloadCount).isOne()
        assertThat(result.failedItemCount).isOne()
        assertThat(result.coverage.normalization).isEqualTo(NaraCollectionCoverageCheck.INVALID)
        assertThat(assertThrows<MateException> { complete(run) }.errorCode).isEqualTo(NaraCollectionCoverageErrorCode.INVALID_EVIDENCE)
    }

    @Test fun `completion rollback also removes tentative verification when notice link consistency fails`() {
        val run = create.create(runCommand("rollback-proof")).collectionRunId
        accept(run, "rollback-proof", total = 1, items = "[${item("2026-09-09 09:10:00", "검증 롤백") }]")
        assertThat(snapshot(run).coverage!!.status).isEqualTo(NaraCollectionCoverageStatus.VERIFIED)
        jdbc.update("DELETE FROM nara_collection_run_notices WHERE collection_run_id=?", run)
        assertThrows<MateException> { complete(run) }
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM nara_collection_coverage_verifications WHERE collection_run_id=?",
                Int::class.java,
                run,
            ),
        ).isZero()
    }

    @Test fun `evidence reader detects identity limit before materializing arrays`() {
        val run = create.create(runCommand("bounded-read")).collectionRunId
        accept(run, "bounded-read")
        jdbc.update(
            "UPDATE nara_collection_coverage_pages SET row_identities=array_fill('x'::text, ARRAY[100001]) WHERE collection_run_id=?",
            run,
        )
        val coverage = snapshot(run).coverage!!
        assertThat(coverage.status).isEqualTo(NaraCollectionCoverageStatus.INVALID)
        assertThat(coverage.reason).isEqualTo(NaraCollectionCoverageReason.PAGE_LIMIT_EXCEEDED)
        assertThat(coverage.groups).isEmpty()
    }

    @Test fun `legacy missing pagination metadata keeps old completion semantics`() {
        val run = create.create(runCommand("legacy", null))
        assertThat(run.coveragePlan).isNull()
        val command =
            sourceCommand(
                run.collectionRunId,
                "legacy",
            ).copy(payloadJson = json.readTree("""{"response":{"header":{"resultCode":"00"},"body":{"items":[]}}}"""))
        ingest.ingest(command)
        process("legacy")
        assertThat(snapshot(run.collectionRunId).readyToComplete).isTrue()
        assertThat(complete(run.collectionRunId).coverage!!.status).isEqualTo(NaraCollectionCoverageStatus.LEGACY_UNVERIFIED)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_pages", Int::class.java)).isZero()
    }

    @Test fun `explicit header only no data normalizes and certifies without invented page metadata`() {
        val run = create.create(runCommand("explicit-zero")).collectionRunId
        ingest.ingest(
            sourceCommand(
                run,
                "explicit-zero",
            ).copy(payloadJson = json.readTree("""{"response":{"header":{"resultCode":"03","resultMsg":"NODATA_ERROR"}}}""")),
        )
        process("explicit-zero")
        assertThat(snapshot(run).processedPayloadCount).isOne()
        assertThat(complete(run).coverage!!.status).isEqualTo(NaraCollectionCoverageStatus.VERIFIED)
        val stored =
            jdbc.queryForMap(
                "SELECT response_kind, response_page, response_page_size FROM nara_collection_coverage_pages WHERE collection_run_id=?",
                run,
            )
        assertThat(stored["response_kind"]).isEqualTo("EXPLICIT_NO_DATA")
        assertThat(stored["response_page"]).isNull()
        assertThat(stored["response_page_size"]).isNull()
    }

    @Test fun `failed run preserves only finished group once while pending group is never inferred`() {
        val changed = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
        val run = create.create(runCommand("partial-groups", plan.copy(expectedGroups = listOf(group, changed)))).collectionRunId
        accept(run, "finished-group")
        accept(run, "pending-group", selected = changed, process = false)
        val command = NaraCollectionRunOperationFailureCommand(run, operation, "SOURCE_FAILURE", "다른 조회 그룹 수집 실패")
        failure.fail(command)
        val first =
            jdbc.queryForMap(
                "SELECT query_type, verified_at FROM nara_collection_coverage_verifications WHERE collection_run_id=?",
                run,
            )
        assertThat(first["query_type"]).isEqualTo("REGISTERED_AT")
        assertThat(snapshot(run).coverage!!.verifiedAt).isNull()
        assertThat(failure.fail(command).duplicate).isTrue()
        assertThat(
            jdbc.queryForMap("SELECT query_type, verified_at FROM nara_collection_coverage_verifications WHERE collection_run_id=?", run),
        ).isEqualTo(first)
        process("pending-group")
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM nara_collection_coverage_verifications WHERE collection_run_id=?",
                Int::class.java,
                run,
            ),
        ).isOne()
        assertThat(jdbc.queryForObject("SELECT status FROM nara_collection_runs WHERE id=?", String::class.java, run)).isEqualTo("FAILED")
    }

    @Test fun `failed normalization of another group does not erase successful group certification`() {
        val changed = group.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
        val run = create.create(runCommand("failed-other-group", plan.copy(expectedGroups = listOf(group, changed)))).collectionRunId
        accept(run, "successful-group")
        val bad =
            sourceCommand(
                run,
                "bad-group",
                selected = changed,
            ).copy(payloadJson = json.readTree(payload().replace("\"00\"", "\"99\"")))
        ingest.ingest(bad)
        process("bad-group")
        assertThat(snapshot(run).failedPayloadCount).isOne()
        failure.fail(NaraCollectionRunOperationFailureCommand(run, operation, "INVALID_EVIDENCE", "원천 응답 실패"))
        assertThat(
            jdbc.queryForList(
                "SELECT query_type FROM nara_collection_coverage_verifications WHERE collection_run_id=?",
                String::class.java,
                run,
            ),
        ).containsExactly("REGISTERED_AT")
    }

    @Test fun `last strict ingress holds completion until commit then current pending job still prevents certification`() {
        val run = create.create(runCommand("strict-lock")).collectionRunId
        val accepted = CountDownLatch(1)
        val release = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            try {
                val ingestion =
                    executor.submit {
                        TransactionTemplate(transactionManager).executeWithoutResult {
                            ingest.ingest(sourceCommand(run, "strict-lock"))
                            accepted.countDown()
                            check(release.await(5, TimeUnit.SECONDS))
                        }
                    }
                assertThat(accepted.await(5, TimeUnit.SECONDS)).isTrue()
                val finishing = executor.submit<Any> { complete(run) }
                assertThrows<TimeoutException> { finishing.get(100, TimeUnit.MILLISECONDS) }
                release.countDown()
                ingestion.get(5, TimeUnit.SECONDS)
                val error = assertThrows<ExecutionException> { finishing.get(5, TimeUnit.SECONDS) }
                assertThat((error.cause as MateException).errorCode).isEqualTo(NaraCollectionCoverageErrorCode.INCOMPLETE_EVIDENCE)
                process("strict-lock")
                val first = executor.submit<Any> { complete(run) }
                val second = executor.submit<Any> { complete(run) }
                first.get(5, TimeUnit.SECONDS)
                second.get(5, TimeUnit.SECONDS)
                assertThat(
                    jdbc.queryForObject(
                        "SELECT count(*) FROM nara_collection_coverage_verifications WHERE collection_run_id=?",
                        Int::class.java,
                        run,
                    ),
                ).isOne()
            } finally {
                release.countDown()
            }
        }
    }

    @Test fun `concurrent strict same page with different key accepts one immutable raw`() {
        val run = create.create(runCommand("concurrent-page")).collectionRunId
        val startBoth = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val futures =
                (1..2).map { i ->
                    executor.submit<Boolean> {
                        startBoth.await(5, TimeUnit.SECONDS)
                        try {
                            ingest.ingest(sourceCommand(run, "concurrent-$i"))
                            true
                        } catch (error: MateException) {
                            assertThat(error.errorCode).isEqualTo(NaraCollectionCoverageErrorCode.PAGE_CONFLICT)
                            false
                        }
                    }
                }
            startBoth.countDown()
            assertThat(futures.map { it.get(5, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(true, false)
        }
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_pages WHERE collection_run_id=?", Int::class.java, run),
        ).isOne()
    }

    @Test fun `actual list finalizer treats unchanged and stale replay as processed without overwriting newest notice`() {
        listOf("2026-09-09 09:10:00" to "최신 공고", "2026-09-09 09:10:00" to "최신 공고", "2026-09-09 09:00:00" to "과거 공고").forEachIndexed {
            i,
            (version, name),
            ->
            val run = create.create(runCommand("replay-$i")).collectionRunId
            accept(run, "replay-$i", total = 1, items = "[${item(version, name)}]")
            val state = snapshot(run)
            assertThat(state.processedPayloadCount).isOne()
            assertThat(state.failedItemCount).isZero()
            assertThat(state.coverage!!.normalization).isEqualTo(NaraCollectionCoverageCheck.COMPLETE)
            assertThat(complete(run).coverage!!.status).isEqualTo(NaraCollectionCoverageStatus.VERIFIED)
        }
        assertThat(
            jdbc.queryForObject("SELECT notice_name FROM bid_notices WHERE bid_ntce_no='MAT225-REPLAY'", String::class.java),
        ).isEqualTo("최신 공고")
    }

    private fun runCommand(
        key: String,
        coverage: NaraCollectionCoveragePlanCommand? = plan,
    ) = NaraCollectionRunCreateCommand(
        key,
        NaraCollectionMode.INCREMENTAL,
        start,
        start.plusMinutes(30).minusSeconds(1),
        listOf(operation),
        coverage,
    )

    private fun snapshot(run: Long) = readiness.getReadiness(NaraCollectionRunOperationReadinessQuery(run, operation))

    private fun complete(run: Long) = completion.complete(NaraCollectionRunOperationCompleteCommand(run, operation))

    private fun process(key: String) {
        worker.process(
            jdbc.queryForObject("SELECT id FROM nara_source_payload_processing_jobs WHERE request_key=?", Long::class.java, key)!!,
        )
    }

    private fun accept(
        run: Long,
        key: String,
        total: Int = 0,
        items: String = "[]",
        selected: NaraCollectionCoverageGroupCommand = group,
        process: Boolean = true,
    ) {
        ingest.ingest(sourceCommand(run, key, total, items, selected))
        if (process) process(key)
    }

    private fun sourceCommand(
        run: Long,
        key: String,
        total: Int = 0,
        items: String = "[]",
        selected: NaraCollectionCoverageGroupCommand = group,
    ) = BidNoticeListSourcePayloadIngestCommand(
        "NARA",
        selected.sourceOperation,
        SourceCollectionMode.INCREMENTAL,
        key,
        json.readTree(
            """{"inqryDiv":"${selected.queryType.inqryDiv}","pageNo":1,"numOfRows":2,"inqryBgnDt":"202609090900","inqryEndDt":"202609090929"}""",
        ),
        json.readTree(payload(total, items)),
        start.plusMinutes(31),
        run,
        operation,
    )

    private fun payload(
        total: Int = 0,
        items: String = "[]",
    ) =
        """{"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"pageNo":1,"numOfRows":2,"totalCount":$total,"items":$items}}}"""

    private fun item(
        version: String,
        name: String,
    ) =
        """{"bidNtceNo":"MAT225-REPLAY","bidNtceOrd":"00","bidNtceNm":"$name","bidNtceDt":"2026-09-09 09:00:00","bidQlfctRgstDt":"2026-09-09 18:00:00","cntrctCnclsMthdNm":"제한경쟁","sucsfbidMthdNm":"적격심사","bsnsDivNm":"공사","ntceKindNm":"등록공고","rgstDt":"2026-09-09 09:00:00","chgDt":"$version","bidBeginDt":"2026-09-09 10:00:00","bidClseDt":"2026-09-10 10:00:00","opengDt":"2026-09-11 10:00:00","asignBdgtAmt":"1000","presmptPrce":"2000"}"""
}
