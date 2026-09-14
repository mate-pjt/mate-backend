package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.scheduler.nara.NaraSourcePayloadJobRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPreparationUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionPreviewUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCollectionQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadJobFinalizer
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadPreparedResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobClaimService
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobDispatcher
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class NaraRangeBoundJobFenceIntegrationTest : NaraRangeBoundJobIntegrationSupport() {
    @Test
    fun `valid bound worker claims prepares and completes an actual accepted empty page`() {
        val attempt = bound()
        val job = accept(attempt)
        val claim = claimService.claim(job)!!
        assertThat(claim.rangeOwnership?.runId).isEqualTo(attempt.runId)
        assertThat(finalizer.finalize(claim, handler.prepare(claim))).isTrue()
        assertThat(jobState(job)["status"]).isEqualTo("PROCESSED")
        assertThat(jobState(job)["processing_attempt_count"]).isEqualTo(1)
    }

    @Test
    fun `actual claim waiting on job row rolls back token status and attempts at lease and hard deadline`() {
        for (expiry in listOf(120L, 1800L)) {
            clean()
            val job = accept(bound())
            val before = jobState(job)
            val entered = CountDownLatch(1)
            val pid = AtomicInteger()
            val updated = AtomicBoolean()
            doAnswer { invocation ->
                pid.set(backendPid())
                entered.countDown()
                val result = invocation.callRealMethod() as NaraSourcePayloadJobClaimResult
                assertThat(result.processingAttemptCount).isEqualTo(1)
                assertThat(jobState(job)["processing_token"]).isEqualTo(result.processingToken)
                updated.set(true)
                result
            }.`when`(jobTarget()).claim(
                any(NaraSourcePayloadJobClaimCommand::class.java) ?: NaraSourcePayloadJobClaimCommand(
                    job,
                    UUID.randomUUID(),
                    now.atOffset(ZoneOffset.UTC),
                    now.minusSeconds(600).atOffset(ZoneOffset.UTC),
                    4,
                ),
            )
            blockedWrite(
                lock = { jdbc.queryForList("SELECT id FROM nara_source_payload_processing_jobs WHERE id=? FOR UPDATE", job) },
                entered = entered,
                pid = pid,
                whileBlocked = { clock.current.set(now.plusSeconds(expiry)) },
                write = { claimService.claim(job) },
            )
            assertThat(updated).isTrue()
            assertThat(jobState(job)).isEqualTo(before)
        }
    }

    @Test
    fun `actual claim supplies owner and a prepared page loses authority with the same processing token`() {
        val attempt = bound()
        val job = accept(attempt)
        val claim = claimService.claim(job)!!
        assertThat(claim.rangeOwnership?.attemptId).isEqualTo(attempt.attemptId)
        val prepared = handler.prepare(claim)
        val before = jobState(job)
        clock.current.set(now.plusSeconds(120))
        assertFenced { finalizer.finalize(claim, prepared) }
        assertThat(jobState(job)).isEqualTo(before)
    }

    @Test
    fun `page and batch failure cannot attach actual A claim to existing B raw or run`() {
        val a = claimService.claim(accept(bound()))!!
        val b = claimService.claim(accept(bound(7200)))!!
        val preparedB = handler.prepare(b) as BidNoticeListSourcePayloadPreparedResult.Page
        assertThat(rawId(a.jobId)).isNotEqualTo(preparedB.sourcePayloadId)
        assertThat(count("bid_notice_source_payloads")).isEqualTo(2)
        val before = jobState(a.jobId)
        val mismatches =
            listOf(
                preparedB,
                preparedB.copy(sourcePayloadId = rawId(a.jobId)),
                BidNoticeListSourcePayloadPreparedResult.BatchFailure(preparedB.sourcePayloadId, 0, preparedB.processedAt, "bad envelope"),
            )
        for (prepared in mismatches) {
            assertThat(assertThrows<MateException> { finalizer.finalize(a, prepared) }.errorCode)
                .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            assertThat(jobState(a.jobId)).isEqualTo(before)
            assertThat(count("bid_notice_source_payload_failures")).isZero()
            assertThat(count("nara_collection_run_notices")).isZero()
        }
    }

    @Test
    fun `actual notice advisory wait expires ownership and rolls back later notice and job writes`() {
        val job = accept(bound(), noticePayload())
        val claim = claimService.claim(job)!!
        val prepared = handler.prepare(claim) as BidNoticeListSourcePayloadPreparedResult.Page
        assertThat(prepared.upsertCommands).hasSize(1)
        val before = jobState(job)
        val entered = CountDownLatch(1)
        val pid = AtomicInteger()
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            pid.set(backendPid())
            entered.countDown()
            result
        }.`when`(jobTarget()).findClaimForUpdate(job, claim.processingToken)
        blockedWrite(
            lock = { jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,174))", noticeNumber) },
            entered = entered,
            pid = pid,
            whileBlocked = { clock.current.set(now.plusSeconds(120)) },
            write = { finalizer.finalize(claim, prepared) },
        )
        assertThat(count("bid_notices")).isZero()
        assertThat(count("bid_notice_attachments")).isZero()
        assertThat(jobState(job)).isEqualTo(before)
    }

    @Test
    fun `final fence rolls back actual notice attachment recheck event notification run notice parse failure and completion writes`() {
        val job = accept(bound(), noticePayload(includeFailure = true))
        val claim = claimService.claim(job)!!
        val prepared = handler.prepare(claim) as BidNoticeListSourcePayloadPreparedResult.Page
        assertThat(prepared.parseResult.parsedItems).hasSize(1)
        assertThat(prepared.parseResult.itemFailures).hasSize(1)
        val noticeId =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,source_version_at) " +
                    "VALUES (?,'00','original','CONSTRUCTION','NORMAL',?) RETURNING id",
                Long::class.java,
                noticeNumber,
                now.minusSeconds(86400).atOffset(ZoneOffset.UTC),
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at) VALUES (?,?)",
            noticeId,
            now.minusSeconds(60).atOffset(ZoneOffset.UTC),
        )
        val accountId =
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES ('range-fence@example.com','ACTIVE') RETURNING id",
                Long::class.java,
            )!!
        jdbc.update(
            "INSERT INTO account_bid_notice_alerts(account_id,bid_notice_id,registered_at,created_at,updated_at) VALUES (?,?,?,?,?)",
            accountId,
            noticeId,
            now.minusSeconds(60).atOffset(ZoneOffset.UTC),
            now.minusSeconds(60).atOffset(ZoneOffset.UTC),
            now.atOffset(ZoneOffset.UTC),
        )
        val before = jobState(job)
        val observed = AtomicBoolean()
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            assertThat(result).isEqualTo(true)
            assertThat(
                jdbc.queryForObject("SELECT notice_name FROM bid_notices WHERE id=?", String::class.java, noticeId),
            ).isEqualTo("변경된 공고")
            for (table in downstreamTables) assertThat(count(table)).describedAs("actual INSERT in %s", table).isPositive()
            assertThat(
                jdbc.queryForObject("SELECT count(*) FROM bid_notice_alert_events WHERE dispatched_at IS NOT NULL", Int::class.java),
            ).isEqualTo(1)
            assertThat(jobState(job)["status"]).isEqualTo("PARTIALLY_PROCESSED")
            observed.set(true)
            clock.current.set(now.plusSeconds(120))
            result
        }.`when`(jobTarget()).complete(
            any(NaraSourcePayloadJobCompleteCommand::class.java) ?: NaraSourcePayloadJobCompleteCommand(
                job,
                claim.processingToken,
                NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                2,
                1,
                1,
                0,
                now.atOffset(ZoneOffset.UTC),
            ),
        )
        assertFenced { finalizer.finalize(claim, prepared) }
        assertThat(observed).isTrue()
        assertThat(
            jdbc.queryForObject("SELECT notice_name FROM bid_notices WHERE id=?", String::class.java, noticeId),
        ).isEqualTo("original")
        for (table in downstreamTables) assertThat(count(table)).describedAs("rollback of %s", table).isZero()
        assertThat(jobState(job)).isEqualTo(before)
    }
}

@SpringBootTest(properties = ["mate.nara.range-collection.enabled=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, NaraRangeBoundJobIntegrationSupport.TimeConfiguration::class)
abstract class NaraRangeBoundJobIntegrationSupport {
    // 수동 worker·복구 쿼리 검증은 유지하고 cleanup과 경합하는 자율 스케줄러만 격리한다.
    @MockitoBean private lateinit var recoveryScheduler: NaraSourcePayloadJobRecoveryScheduler

    // DB 접수·예약 계약은 허용된 실행 조건으로 검증하고 비활성 경계는 별도 회귀에서 검사한다.
    @MockitoBean private lateinit var collectionAvailability: ManualCollectionAvailabilityPort

    @Autowired protected lateinit var create: NaraRangeCollectionCreateUseCase

    @Autowired protected lateinit var preview: NaraRangeCollectionPreviewUseCase

    @Autowired protected lateinit var query: NaraRangeCollectionQueryUseCase

    @Autowired protected lateinit var prepare: NaraRangeAttemptPreparationUseCase

    @Autowired protected lateinit var claim: NaraRangeAttemptClaimUseCase

    @Autowired protected lateinit var ingest: BidNoticeListSourcePayloadIngestionUseCase

    @Autowired protected lateinit var claimService: NaraSourcePayloadJobClaimService

    @Autowired protected lateinit var handler: BidNoticeListSourcePayloadJobHandler

    @Autowired protected lateinit var finalizer: BidNoticeListSourcePayloadJobFinalizer

    @Autowired protected lateinit var jdbc: JdbcTemplate

    @Autowired protected lateinit var json: JsonMapper

    @Autowired protected lateinit var transactions: PlatformTransactionManager

    @Autowired protected lateinit var clock: TestClock

    @MockitoSpyBean protected lateinit var jobs: NaraSourcePayloadProcessingJobPort

    @MockitoBean protected lateinit var dispatcher: NaraSourcePayloadJobDispatcher
    protected val now: Instant = Instant.parse("2026-09-10T00:00:00Z")
    protected val noticeNumber = "2026091001"
    protected val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    protected val downstreamTables =
        listOf(
            "bid_notice_attachments",
            "bid_notice_result_recheck_states",
            "bid_notice_alert_events",
            "account_notifications",
            "nara_collection_run_notices",
            "bid_notice_source_payload_failures",
        )

    @TestConfiguration(proxyBeanMethods = false)
    class TimeConfiguration {
        @Bean @Primary
        fun boundWorkerClock(): TestClock = TestClock()
    }

    class TestClock : Clock() {
        val current = AtomicReference(Instant.parse("2026-09-10T00:00:00Z"))

        override fun instant(): Instant = current.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = Clock.fixed(instant(), zone)
    }

    @BeforeEach
    fun clean() {
        jdbc.execute(
            "TRUNCATE nara_range_collection_requests,nara_range_collection_policy_events," +
                "nara_collection_coverage_managed_scopes,nara_collection_runs,nara_source_payload_processing_jobs," +
                "bid_notices,accounts RESTART IDENTITY CASCADE",
        )
        jdbc.execute("UPDATE nara_range_collection_group_guards SET policy_sequence=0")
        clock.current.set(now)
    }

    protected fun bound(secondsAgo: Long = 3600): NaraRangeAttemptResult {
        val selection = NaraRangeSelection(now.minusSeconds(secondsAgo), now.minusSeconds(secondsAgo - 1800), setOf(group))
        val plan = preview.preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.FORCE, 100))
        val request =
            create.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    NaraRangeRequestMode.FORCE,
                    100,
                    "worker 저장 검산",
                    true,
                    NaraRangePreviewConfirmation(plan.previewedAt, plan.plan.stateFingerprint),
                    "worker-test",
                ),
            )
        val target =
            query
                .find(NaraRangeDetailQuery(request.requestId))
                .targets.items
                .single()
        val ready = prepare.prepare(NaraRangeAttemptPrepareCommand(target.targetId))
        return claim.claim(
            NaraRangeAttemptClaimCommand(ready.requestId, ready.targetId, ready.attemptId, ready.dagRunId, UUID.randomUUID()),
        )
    }

    protected fun accept(
        attempt: NaraRangeAttemptResult?,
        payload: String = """{"response":{"header":{"resultCode":"03"}}}""",
    ): Long {
        val date = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneId.of("Asia/Seoul"))
        val start = date.format(attempt?.coveragePlan?.windowStart ?: now.minusSeconds(3600))
        val end = date.format(attempt?.coveragePlan?.windowEndExclusive?.minusSeconds(60) ?: now.minusSeconds(1860))
        val key = UUID.randomUUID().toString()
        ingest.ingest(
            BidNoticeListSourcePayloadIngestCommand(
                "NARA",
                group.sourceOperation,
                SourceCollectionMode.BACKFILL,
                key,
                json.readTree("""{"inqryDiv":"1","pageNo":1,"numOfRows":100,"inqryBgnDt":"$start","inqryEndDt":"$end"}"""),
                json.readTree(payload),
                now.atOffset(ZoneOffset.UTC),
                attempt?.runId,
                if (attempt == null) null else NaraCollectionRunOperation.BID_NOTICE_LIST,
                rangeOwnership =
                    attempt?.let {
                        kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership(
                            it.attemptId,
                            it.runId!!,
                            it.claim!!.claimKey,
                            it.claim!!.generation,
                        )
                    },
            ),
        )
        return jdbc.queryForObject("SELECT id FROM nara_source_payload_processing_jobs WHERE request_key=?", Long::class.java, key)!!
    }

    protected fun noticePayload(includeFailure: Boolean = false): String {
        val extra = if (includeFailure) ",{\"bidNtceNo\":\"2026091002\",\"bidNtceOrd\":\"00\"}" else ""
        return """{"response":{"header":{"resultCode":"00"},"body":{"pageNo":1,"numOfRows":100,"totalCount":${if (includeFailure) 2 else 1},"items":[{
            "bidNtceNo":"$noticeNumber","bidNtceOrd":"00","bidNtceNm":"변경된 공고","bidNtceDt":"2026-09-10 08:00:00",
            "bidQlfctRgstDt":"2026-09-10 18:00:00","cntrctCnclsMthdNm":"제한경쟁","sucsfbidMthdNm":"적격심사",
            "ntceKindNm":"변경공고","rgstDt":"2026-09-10 08:00:00","chgDt":"2026-09-10 08:30:00",
            "bidBeginDt":"2026-09-10 09:00:00","bidClseDt":"2026-09-11 10:00:00","opengDt":"2026-09-12 11:00:00",
            "ntceSpecFileNm1":"notice.pdf","ntceSpecDocUrl1":"https://www.g2b.go.kr/pn/pnp/pnpe/UntyAtchFile/downloadFile.do?bidPbancNo=$noticeNumber&bidPbancOrd=00&fileSeq=1"
        }$extra]}}}"""
    }

    protected fun jobTarget(): NaraSourcePayloadProcessingJobPort = AopTestUtils.getUltimateTargetObject(jobs)

    protected fun rawId(job: Long): Long =
        jdbc.queryForObject("SELECT id FROM bid_notice_source_payloads WHERE processing_job_id=?", Long::class.java, job)!!

    protected fun count(table: String): Int = jdbc.queryForObject("SELECT count(*) FROM $table", Int::class.java)!!

    protected fun jobState(job: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT status,processing_token,processing_attempt_count,processing_started_at,next_retry_at," +
                "succeeded_item_count,failed_item_count,error_message FROM nara_source_payload_processing_jobs WHERE id=?",
            job,
        )

    protected fun backendPid(): Int = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!

    protected fun tx(): TransactionTemplate =
        TransactionTemplate(transactions).apply {
            isolationLevel =
                TransactionDefinition.ISOLATION_READ_COMMITTED
        }

    protected fun assertFenced(write: () -> Unit) {
        assertThat(assertThrows<MateException> { write() }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.WRITE_FENCED)
    }

    // 실제 SQL 진입 PID와 blocker 관계가 보인 뒤에만 Clock을 바꿔 타이밍 운에 의존하지 않는다.
    protected fun blockedWrite(
        lock: () -> Unit,
        entered: CountDownLatch,
        pid: AtomicInteger,
        whileBlocked: () -> Unit,
        write: () -> Unit,
    ) {
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val blocker =
            pool.submit(
                Callable {
                    tx().executeWithoutResult {
                        lock()
                        locked.countDown()
                        check(release.await(20, TimeUnit.SECONDS))
                    }
                },
            )
        try {
            check(locked.await(10, TimeUnit.SECONDS))
            val worker = pool.submit(Callable { assertFenced(write) })
            check(entered.await(10, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            var blocked = false
            while (System.nanoTime() < deadline) {
                if (jdbc.queryForObject("SELECT cardinality(pg_blocking_pids(?))>0", Boolean::class.java, pid.get()) ==
                    true
                ) {
                    blocked = true
                    break
                }
                Thread.sleep(20)
            }
            check(blocked) { "actual worker PID ${pid.get()} never entered database lock wait" }
            whileBlocked()
            release.countDown()
            blocker.get(10, TimeUnit.SECONDS)
            worker.get(10, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(25, TimeUnit.SECONDS))
        }
    }
}
