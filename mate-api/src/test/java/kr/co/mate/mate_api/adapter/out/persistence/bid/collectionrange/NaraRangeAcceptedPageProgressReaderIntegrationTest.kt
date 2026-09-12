package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageSnapshot
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAcceptedPageProgressPort
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.IllegalTransactionStateException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class NaraRangeAcceptedPageProgressReaderIntegrationTest {
    @Autowired private lateinit var reader: NaraRangeAcceptedPageProgressPort

    @Autowired private lateinit var create: NaraCollectionRunCreateUseCase

    @Autowired private lateinit var ingest: BidNoticeListSourcePayloadIngestionUseCase

    @Autowired private lateinit var worker: NaraSourcePayloadJobCoordinator

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var dsl: DSLContext

    @Autowired private lateinit var transactions: PlatformTransactionManager

    @Autowired private lateinit var json: JsonMapper

    @MockitoBean private lateinit var dispatcher: NaraSourcePayloadJobDispatcher

    // 수동 worker·실제 DB 검증은 유지하고 TRUNCATE와 경합하는 자율 복구 조회만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    private val start = OffsetDateTime.parse("2026-09-08T15:00:00Z")
    private val source = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK
    private val registered = NaraCollectionCoverageGroup(source, NaraBidNoticeQueryType.REGISTERED_AT)
    private val changed = registered.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)

    @BeforeEach fun clean() {
        jdbc.execute(
            "TRUNCATE TABLE nara_range_collection_requests, nara_range_collection_policy_events, " +
                "nara_collection_coverage_managed_scopes, nara_collection_runs, nara_source_payload_processing_jobs, bid_notices RESTART IDENTITY CASCADE",
        )
    }

    @Test fun `actual explicit header only no data stays accepted before and after normalizer without inventing response numbers`() {
        val run = run()
        accept(run, noData = true)
        val before = read(run)
        // LIST 접수는 PENDING operation에 원문을 저장하며 실행 상태를 RUNNING으로 합성하지 않는다.
        assertThat(before.operationStatus).isEqualTo(NaraCollectionRunOperationStatus.PENDING)
        assertThat(before.coveragePlan.windowEndExclusive).isEqualTo(start.plusMinutes(30).toInstant())
        assertThat(before.coveragePlan.expectedGroups.toList()).containsExactly(changed, registered)
        assertThat(before.groups.map { it.group }).containsExactly(changed, registered)
        assertThat(before.groups[0].pages).isEmpty()
        assertThat(
            before.groups[1]
                .pages
                .single()
                .normalizationStatus,
        ).isEqualTo(NaraSourcePayloadJobStatus.RECEIVED)
        worker.process(jobId())
        val page = read(run).groups[1].pages.single()
        assertThat(page.normalizationStatus).isEqualTo(NaraSourcePayloadJobStatus.PROCESSED)
        assertThat(page.totalCount).isZero()
        assertThat(page.itemCount).isZero()
        assertThat(jdbc.queryForMap("SELECT response_page, response_page_size, response_kind FROM nara_collection_coverage_pages"))
            .containsEntry(
                "response_page",
                null,
            ).containsEntry("response_page_size", null)
            .containsEntry("response_kind", "EXPLICIT_NO_DATA")
    }

    @Test fun `page order is stable while actual per page total drift and absent pages remain unmodified`() {
        val run = run()
        accept(run, page = 3, total = 8)
        accept(run, page = 1, total = 6)
        val pages = read(run).groups.single { it.group == registered }.pages
        assertThat(pages.map { it.pageNo }).containsExactly(1, 3)
        assertThat(pages.map { it.totalCount }).containsExactly(6L, 8L)
        assertThat(pages.map { it.itemCount }).containsExactly(2, 2)
    }

    @ParameterizedTest
    @EnumSource(NaraSourcePayloadJobStatus::class)
    fun `processing waiting and failed jobs never disappear from accepted pages`(status: NaraSourcePayloadJobStatus) {
        val run = run()
        accept(run)
        jdbc.update(
            """UPDATE nara_source_payload_processing_jobs SET status=?,
            processing_token=CASE WHEN ?='PROCESSING' THEN ?::uuid ELSE NULL END,
            processing_started_at=CASE WHEN ?='PROCESSING' THEN now() ELSE NULL END,
            next_retry_at=CASE WHEN ?='RETRY_WAIT' THEN now() ELSE NULL END,
            succeeded_item_count=CASE WHEN ?='PROCESSED' THEN 2 WHEN ?='PARTIALLY_PROCESSED' THEN 1 ELSE 0 END,
            failed_item_count=CASE WHEN ?='PARTIALLY_PROCESSED' THEN 1 ELSE 0 END""",
            status.name,
            status.name,
            UUID.randomUUID().toString(),
            status.name,
            status.name,
            status.name,
            status.name,
            status.name,
        )
        assertThat(
            read(run)
                .groups[1]
                .pages
                .single()
                .normalizationStatus,
        ).isEqualTo(status)
    }

    @ParameterizedTest
    @MethodSource("corruptions")
    fun `typed metadata and stored linkage damage rejects the entire snapshot`(sql: String) {
        val run = run()
        accept(run)
        // 각 반례는 독립 transaction에서 원래 fixture로 복구한다. 테스트 전용 손상을 실제 DB로 읽는다.
        transaction(false).execute { tx ->
            jdbc.execute(sql)
            assertInvalid { reader.read(run) }
            tx.setRollbackOnly()
        }
    }

    @Test fun `missing metadata and raw orphan are detected in both directions`() {
        val run = run()
        accept(run)
        transaction(false).execute { tx ->
            jdbc.execute("DELETE FROM nara_collection_coverage_pages")
            assertInvalid { reader.read(run) }
            tx.setRollbackOnly()
        }
        transaction(false).execute { tx ->
            jdbc.execute("DELETE FROM nara_collection_coverage_pages")
            jdbc.execute("UPDATE nara_source_payload_processing_jobs SET collection_run_id=NULL, collection_operation=NULL")
            // job와 metadata가 모두 0이어도 해당 run raw 1개를 고아로 검출해야 한다.
            assertInvalid { reader.read(run) }
            tx.setRollbackOnly()
        }
    }

    @Test fun `cross run metadata raw links fail even when all three per run counts are equal`() {
        val a = run()
        val b = run()
        accept(a)
        accept(b, page = 2)
        jdbc.update("UPDATE nara_collection_coverage_pages SET collection_run_id=CASE WHEN collection_run_id=? THEN ? ELSE ? END", a, b, a)
        assertInvalid { read(a) }
        assertInvalid { read(b) }
    }

    @Test fun `unknown status source query and plan enums produce NRC010 instead of valueOf exceptions`() {
        val run = run()
        accept(run)
        val mutations =
            listOf(
                "nara_source_payload_processing_jobs" to "status='UNKNOWN'",
                "nara_collection_runs" to "status='UNKNOWN'",
                "nara_collection_run_operations" to "status='UNKNOWN'",
                "nara_collection_coverage_groups" to "source_operation='UNKNOWN'",
                "nara_collection_coverage_groups" to "query_type='UNKNOWN'",
                "nara_collection_coverage_pages" to "response_kind='UNKNOWN'",
                "nara_collection_coverage_plans" to "version=2",
            )
        mutations.forEach { (table, set) ->
            transaction(false).execute { tx ->
                dropChecks(table)
                // 두 그룹을 같은 미지원 값으로 합쳐 PK 충돌을 만들지 않도록 한 그룹만 손상시킨다.
                val where = if (table == "nara_collection_coverage_groups") " WHERE query_type='REGISTERED_AT'" else ""
                jdbc.execute("UPDATE $table SET $set$where")
                assertInvalid { reader.read(run) }
                tx.setRollbackOnly()
            }
        }
    }

    @Test fun `orphan LIST table raw with both operation declarations damaged is never hidden as an empty group`() {
        val target = run()
        val owner = run()
        accept(owner)
        jdbc.update(
            """UPDATE bid_notice_source_payloads SET collection_run_id=?, operation='UNKNOWN',
            collection_operation='LICENSE_LIMIT'""",
            target,
        )
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM nara_source_payload_processing_jobs WHERE collection_run_id=?",
                Int::class.java,
                target,
            ),
        ).isZero()
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM nara_collection_coverage_pages WHERE collection_run_id=?", Int::class.java, target),
        ).isZero()
        assertInvalid { read(target) }
    }

    @Test fun `run without immutable coverage plan cannot become an empty valid snapshot`() {
        val legacy =
            create
                .create(
                    NaraCollectionRunCreateCommand(
                        UUID.randomUUID().toString(),
                        NaraCollectionMode.BACKFILL,
                        start,
                        start.plusMinutes(30).minusSeconds(1),
                        listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                    ),
                ).collectionRunId
        assertInvalid { read(legacy) }
        assertInvalid { read(Long.MAX_VALUE) }
    }

    @Test fun `duplicate page identity is not silently overwritten when database uniqueness is damaged`() {
        val run = run()
        accept(run, page = 1)
        accept(run, page = 2)
        transaction(false).execute { tx ->
            jdbc.execute("DROP INDEX uq_nara_source_payload_jobs_bid_notice_page")
            val constraint =
                jdbc.queryForObject(
                    """SELECT conname FROM pg_constraint WHERE conrelid='nara_collection_coverage_pages'::regclass
                AND contype='u' AND pg_get_constraintdef(oid) LIKE '%request_page%'""",
                    String::class.java,
                )!!
            jdbc.execute("ALTER TABLE nara_collection_coverage_pages DROP CONSTRAINT \"$constraint\"")
            jdbc.execute("UPDATE nara_collection_coverage_pages SET request_page=1,response_page=1")
            jdbc.execute("UPDATE nara_source_payload_processing_jobs SET page_no=1")
            assertInvalid { reader.read(run) }
            tx.setRollbackOnly()
        }
    }

    @Test fun `normal unrelated operation is ignored but either one sided LIST declaration is invalid`() {
        val run = run()
        jdbc.update(
            """INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,collection_run_id,collection_operation,page_no,status,query_type)
            VALUES ('LICENSE_LIMIT','other-operation',?,'LICENSE_LIMIT',1,'RECEIVED',NULL)""",
            run,
        )
        assertThat(read(run).groups.flatMap { it.pages }).isEmpty()
        transaction(false).execute { tx ->
            jdbc.execute("UPDATE nara_source_payload_processing_jobs SET collection_operation='BID_NOTICE_LIST'")
            assertInvalid { reader.read(run) }
            tx.setRollbackOnly()
        }
        accept(run)
        jdbc.execute(
            "UPDATE nara_source_payload_processing_jobs SET collection_operation='LICENSE_LIMIT' WHERE payload_type='BID_NOTICE_LIST'",
        )
        assertInvalid { read(run) }
    }

    @ParameterizedTest
    @EnumSource(CapKind::class)
    fun `each source count independently refuses sixty thousand and one before mapping invalid rows`(kind: CapKind) {
        val target = run()
        val owner = if (kind == CapKind.JOB) target else run()
        insertMany(owner, 60_001)
        if (kind != CapKind.JOB) {
            insertManyRaw(owner, if (kind == CapKind.RAW) target else owner)
        }
        if (kind == CapKind.METADATA) {
            jdbc.update(
                """INSERT INTO nara_collection_coverage_pages(processing_job_id,source_payload_id,collection_run_id,source_operation,
                query_type,request_page,request_page_size,window_start,window_end_exclusive,response_page,response_page_size,total_count,
                row_identities,payload_fingerprint,response_kind)
                SELECT processing_job_id,id,?,'GET_BID_PBLANC_LIST_INFO_CNSTWK','REGISTERED_AT',id::integer,2,
                '2026-09-08 15:00Z','2026-09-08 15:30Z',id::integer,2,0,ARRAY[]::text[],repeat('0',64),'PAGE'
                FROM bid_notice_source_payloads""",
                target,
            )
        }
        assertThat(assertThrows<MateException> { read(target) }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
    }

    @Test fun `reader participates in caller transaction and never selects original JSON keys or identity arrays`() {
        val run = run()
        accept(run)
        assertThrows<IllegalTransactionStateException> { reader.read(run) }
        val sql = mutableListOf<String>()
        val observed =
            NaraRangeAcceptedPageProgressReader(
                DSL.using(
                    dsl.configuration().derive(
                        object : DefaultExecuteListener() {
                            override fun executeStart(ctx: ExecuteContext) {
                                ctx.sql()?.let(sql::add)
                            }
                        },
                    ),
                ),
            )
        transaction().execute { observed.read(run) }
        val all = sql.joinToString("\n").lowercase()
        assertThat(all).doesNotContain("request_key", "request_params", "payload_json", "payload_fingerprint", "processing_token")
        assertThat(all).contains("cardinality(")
        assertThat(all.replace(Regex("cardinality\\([^)]*\\)"), "")).doesNotContain("row_identities")
        assertThat(sql.count { it.contains("select", ignoreCase = true) }).isEqualTo(6)
    }

    @Test fun `repeatable read header before ingress commit keeps all later counts and rows in the old atomic snapshot`() {
        val run = run()
        val headerRead = CountDownLatch(1)
        val committed = CountDownLatch(1)
        val first = AtomicBoolean(true)
        val pool = Executors.newSingleThreadExecutor()
        val writer =
            pool.submit(
                Callable {
                    check(headerRead.await(10, TimeUnit.SECONDS))
                    try {
                        accept(run)
                    } finally {
                        committed.countDown()
                    }
                },
            )
        val observed =
            NaraRangeAcceptedPageProgressReader(
                DSL.using(
                    dsl.configuration().derive(
                        object : DefaultExecuteListener() {
                            override fun executeEnd(ctx: ExecuteContext) {
                                if (ctx.sql()?.contains("nara_collection_runs") == true && first.compareAndSet(true, false)) {
                                    headerRead.countDown()
                                    check(committed.await(15, TimeUnit.SECONDS))
                                    writer.get(1, TimeUnit.SECONDS)
                                }
                            }
                        },
                    ),
                ),
            )
        try {
            val before =
                transaction().execute {
                    assertThat(jdbc.queryForObject("SHOW transaction_isolation", String::class.java)).isEqualTo("repeatable read")
                    observed.read(run)
                }!!
            assertThat(before.groups.flatMap { it.pages }).isEmpty()
            assertThat(read(run).groups.flatMap { it.pages }).hasSize(1)
        } finally {
            headerRead.countDown()
            pool.shutdown()
            check(pool.awaitTermination(20, TimeUnit.SECONDS))
        }
    }

    private fun run(): Long =
        create
            .create(
                NaraCollectionRunCreateCommand(
                    UUID.randomUUID().toString(),
                    NaraCollectionMode.BACKFILL,
                    start,
                    start.plusMinutes(30).minusSeconds(1),
                    listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                    NaraCollectionCoveragePlanCommand(
                        1,
                        start,
                        start.plusMinutes(30),
                        2,
                        listOf(registered, changed).map {
                            NaraCollectionCoverageGroupCommand(it.sourceOperation, it.queryType)
                        },
                    ),
                ),
            ).collectionRunId

    private fun accept(
        runId: Long,
        page: Int = 1,
        total: Int = 6,
        noData: Boolean = false,
    ) {
        val payload =
            if (noData) {
                """{"response":{"header":{"resultCode":"03"}}}"""
            } else {
                """{"response":{"header":{"resultCode":"00"},"body":{"pageNo":$page,"numOfRows":2,"totalCount":$total,
                "items":[{"bidNtceNo":"fixture-$page-a","bidNtceOrd":"00"},{"bidNtceNo":"fixture-$page-b","bidNtceOrd":"00"}]}}}"""
            }
        ingest.ingest(
            BidNoticeListSourcePayloadIngestCommand(
                "NARA",
                source,
                SourceCollectionMode.BACKFILL,
                UUID.randomUUID().toString(),
                json.readTree("""{"inqryDiv":"1","pageNo":$page,"numOfRows":2,"inqryBgnDt":"202609090000","inqryEndDt":"202609090029"}"""),
                json.readTree(payload),
                start.plusHours(1),
                runId,
                NaraCollectionRunOperation.BID_NOTICE_LIST,
            ),
        )
    }

    private fun read(runId: Long): NaraRangeAcceptedPageSnapshot = transaction().execute { reader.read(runId) }!!

    private fun transaction(readOnly: Boolean = true) =
        TransactionTemplate(transactions).apply {
            isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
            isReadOnly = readOnly
        }

    private fun jobId(): Long = jdbc.queryForObject("SELECT id FROM nara_source_payload_processing_jobs", Long::class.java)!!

    private fun assertInvalid(action: () -> Any?) {
        assertThat(assertThrows<MateException> { action() }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }

    private fun dropChecks(table: String) {
        jdbc
            .queryForList("SELECT conname FROM pg_constraint WHERE conrelid=?::regclass AND contype='c'", String::class.java, table)
            .forEach { jdbc.execute("ALTER TABLE $table DROP CONSTRAINT \"$it\"") }
    }

    private fun insertMany(
        runId: Long,
        count: Int,
    ) {
        jdbc.update(
            """INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,collection_run_id,collection_operation,
            page_no,status,query_type,business_type) SELECT 'BID_NOTICE_LIST','bulk-'||n,?,'BID_NOTICE_LIST',n,'RECEIVED',
            'REGISTERED_AT','CONSTRUCTION' FROM generate_series(1,?) n""",
            runId,
            count,
        )
    }

    private fun insertManyRaw(
        jobRunId: Long,
        rawRunId: Long,
    ) {
        jdbc.update(
            """INSERT INTO bid_notice_source_payloads(source,operation,collection_mode,request_key,request_params,payload_json,
            fetched_at,item_count,collection_run_id,collection_operation,processing_job_id)
            SELECT 'NARA','GET_BID_PBLANC_LIST_INFO_CNSTWK','BACKFILL','raw-'||id,'{}'::jsonb,'{}'::jsonb,now(),0,?,'BID_NOTICE_LIST',id
            FROM nara_source_payload_processing_jobs WHERE collection_run_id=?""",
            rawRunId,
            jobRunId,
        )
    }

    enum class CapKind { JOB, METADATA, RAW }

    companion object {
        @JvmStatic fun corruptions(): List<String> =
            listOf(
                "UPDATE nara_collection_runs SET window_end=window_end+interval '1 second'",
                "UPDATE nara_collection_runs SET window_start=window_start+interval '1 minute'",
                "UPDATE nara_collection_runs SET deleted_at=now()",
                "UPDATE nara_collection_run_operations SET deleted_at=now()",
                "DELETE FROM nara_collection_run_operations",
                "UPDATE nara_source_payload_processing_jobs SET deleted_at=now()",
                "UPDATE bid_notice_source_payloads SET deleted_at=now()",
                "UPDATE bid_notice_source_payloads SET collection_run_id=NULL,collection_operation=NULL",
                "UPDATE bid_notice_source_payloads SET operation='GET_BID_PBLANC_LIST_INFO_THNG'",
                "UPDATE bid_notice_source_payloads SET item_count=1",
                "UPDATE nara_source_payload_processing_jobs SET item_count=1",
                "UPDATE nara_source_payload_processing_jobs SET query_type='CHANGED_AT'",
                "UPDATE nara_source_payload_processing_jobs SET business_type='GOODS'",
                "UPDATE nara_source_payload_processing_jobs SET page_no=2",
                "UPDATE nara_collection_coverage_pages SET invalid_reason='MALFORMED_RESPONSE'",
                "UPDATE nara_collection_coverage_pages SET source_operation='UNKNOWN'",
                "UPDATE nara_collection_coverage_pages SET query_type='UNKNOWN'",
                "UPDATE nara_collection_coverage_pages SET query_type='BID_NOTICE_NO'",
                "UPDATE nara_collection_coverage_pages SET request_page=2",
                "UPDATE nara_collection_coverage_pages SET request_page=10001",
                "UPDATE nara_collection_coverage_pages SET request_page_size=3",
                "UPDATE nara_collection_coverage_pages SET window_start=window_start+interval '1 minute'",
                "UPDATE nara_collection_coverage_pages SET window_end_exclusive=window_end_exclusive-interval '1 minute'",
                "UPDATE nara_collection_coverage_pages SET response_page=2",
                "UPDATE nara_collection_coverage_pages SET response_page_size=3",
                "UPDATE nara_collection_coverage_pages SET total_count=NULL",
                "UPDATE nara_collection_coverage_pages SET row_identities=ARRAY[]::text[]",
                "UPDATE nara_collection_coverage_pages SET response_kind='EXPLICIT_NO_DATA'",
            )
    }
}
