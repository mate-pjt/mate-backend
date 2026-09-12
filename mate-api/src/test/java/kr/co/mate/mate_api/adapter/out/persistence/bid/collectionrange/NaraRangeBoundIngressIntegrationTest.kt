package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupCommand
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePagePort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCollectionCoveragePreparationPort
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionFinalizer
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeWriteFenceService
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePageMetadata
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import org.springframework.transaction.TransactionDefinition
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NaraRangeBoundIngressIntegrationTest : NaraRangeBoundJobIntegrationSupport() {
    @Autowired private lateinit var ingressFinalizer: BidNoticeListSourcePayloadIngestionFinalizer

    @Autowired private lateinit var preparation: NaraCollectionCoveragePreparationPort

    @Autowired private lateinit var runs: NaraCollectionRunCreateUseCase

    @MockitoSpyBean private lateinit var fence: NaraRangeWriteFenceService

    @MockitoSpyBean private lateinit var pages: NaraCollectionCoveragePagePort

    @Test
    fun `valid bound ingress stores one atomic page and duplicate does not dispatch again`() {
        val command = command(bound())
        val first = ingest.ingest(command)
        assertThat(first.duplicate).isFalse()
        assertPageCounts(1)
        verify(dispatcher).dispatch(jobId(command))
        clearInvocations(dispatcher)

        val duplicate = ingest.ingest(command)
        assertThat(duplicate.id).isEqualTo(first.id)
        assertThat(duplicate.duplicate).isTrue()
        assertPageCounts(1)
        verifyNoInteractions(dispatcher)
    }

    @Test
    fun `bound run rejects missing and another actual owner before inserting a page`() {
        val command = command(bound())
        val other = bound(7200)
        for (owner in listOf(null, ownership(other))) {
            assertFenced { ingest.ingest(command.copy(rangeOwnership = owner)) }
            assertPageCounts(0)
        }
        verifyNoInteractions(dispatcher)
    }

    @Test
    fun `expired reset and terminal owners cannot acknowledge an already accepted duplicate`() {
        for (loss in listOf("expiry", "reset", "terminal")) {
            clean()
            val attempt = bound()
            val command = command(attempt)
            ingest.ingest(command)
            val before = jobState(jobId(command))
            clearInvocations(dispatcher)
            when (loss) {
                "expiry" -> clock.current.set(now.plusSeconds(120))
                "terminal" -> {
                    jdbc.update("UPDATE nara_collection_run_operations SET status='COMPLETED' WHERE collection_run_id=?", attempt.runId)
                    jdbc.update("UPDATE nara_collection_runs SET status='COMPLETED' WHERE id=?", attempt.runId)
                }
                "reset" ->
                    jdbc.update(
                        "INSERT INTO nara_range_collection_policy_events " +
                            "(event_id,source_operation,query_type,window_start,window_end_exclusive," +
                            "event_type,policy_sequence,confirmed_at) " +
                            "VALUES (?,?,'REGISTERED_AT',?,?,'ADMIN_RESUMED',1,?)",
                        UUID.randomUUID().toString(),
                        group.sourceOperation.name,
                        attempt.coveragePlan.windowStart.atOffset(ZoneOffset.UTC),
                        attempt.coveragePlan.windowEndExclusive.atOffset(ZoneOffset.UTC),
                        now.atOffset(ZoneOffset.UTC),
                    )
            }
            assertFenced { ingest.ingest(command) }
            assertPageCounts(1)
            assertThat(jobState(jobId(command))).isEqualTo(before)
            verifyNoInteractions(dispatcher)
        }
    }

    @Test
    fun `duplicate branch rechecks time after its actual existing job lookup`() {
        val command = command(bound())
        ingest.ingest(command)
        clearInvocations(dispatcher)
        val observed = AtomicBoolean()
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            assertThat(result).isNotNull()
            observed.set(true)
            clock.current.set(now.plusSeconds(120))
            result
        }.`when`(jobTarget()).findByRequestKeyIncludingDeleted(command.requestKey)

        assertFenced { ingest.ingest(command) }
        assertThat(observed).isTrue()
        assertPageCounts(1)
        verifyNoInteractions(dispatcher)
    }

    @Test
    fun `valid owner cannot change frozen group query window page size or page bound`() {
        val command = command(bound())
        val invalidCommands =
            listOf(
                command.copy(operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_THNG),
                command.copy(requestParams = params(queryType = "3")),
                command.copy(requestParams = params(start = now.minusSeconds(3660))),
                command.copy(requestParams = params(pageSize = 50)),
                command.copy(requestParams = params(page = 10001)),
            )
        for (invalid in invalidCommands) {
            assertInvalid { ingest.ingest(invalid) }
            assertPageCounts(0)
        }
        verifyNoInteractions(dispatcher)
    }

    @Test
    fun `valid frozen request still accepts malformed and source error response evidence`() {
        for (payload in listOf(
            """{"response":{"header":{"resultCode":"00"},"body":{}}}""",
            """{"response":{"header":{"resultCode":"99"},"body":{"items":[]}}}""",
        )) {
            clean()
            val command = command(bound()).copy(payloadJson = json.readTree(payload))
            assertThat(ingest.ingest(command).duplicate).isFalse()
            assertPageCounts(1)
            assertThat(jdbc.queryForObject("SELECT invalid_reason FROM nara_collection_coverage_pages", String::class.java)).isNotBlank()
        }
    }

    @Test
    fun `standalone and strict unbound ingress remain valid without range owner`() {
        val standalone = command(null)
        assertThat(ingest.ingest(standalone).duplicate).isFalse()
        assertThat(ingest.ingest(standalone).duplicate).isTrue()
        assertThat(count("nara_collection_coverage_pages")).isZero()
        val start = now.minusSeconds(3600).atOffset(ZoneOffset.UTC)
        val end = now.minusSeconds(1800).atOffset(ZoneOffset.UTC)
        val runId =
            runs
                .create(
                    NaraCollectionRunCreateCommand(
                        UUID.randomUUID().toString(),
                        NaraCollectionMode.BACKFILL,
                        start,
                        end.minusSeconds(1),
                        listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                        NaraCollectionCoveragePlanCommand(
                            1,
                            start,
                            end,
                            100,
                            listOf(NaraCollectionCoverageGroupCommand(group.sourceOperation, group.queryType)),
                        ),
                    ),
                ).collectionRunId
        val unbound = command(null).copy(collectionRunId = runId, collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST)
        assertThat(ingest.ingest(unbound).duplicate).isFalse()
        assertThat(ingest.ingest(unbound).duplicate).isTrue()
        assertThat(count("nara_source_payload_processing_jobs")).isEqualTo(2)
        assertThat(count("bid_notice_source_payloads")).isEqualTo(2)
        assertThat(count("nara_collection_coverage_pages")).isEqualTo(1)
    }

    @Test
    fun `reserved orphan run is corruption and is never accepted as legacy`() {
        val runId =
            runs
                .create(
                    NaraCollectionRunCreateCommand(
                        "mate-range-attempt:orphan-ingress",
                        NaraCollectionMode.BACKFILL,
                        now.minusSeconds(3600).atOffset(ZoneOffset.UTC),
                        now.minusSeconds(1801).atOffset(ZoneOffset.UTC),
                        listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
                    ),
                ).collectionRunId
        assertInvalid {
            ingest.ingest(command(null).copy(collectionRunId = runId, collectionOperation = NaraCollectionRunOperation.BID_NOTICE_LIST))
        }
        assertPageCounts(0)
        verifyNoInteractions(dispatcher)
    }

    @Test
    fun `actual group and run lock waits observe expiry before accepting page`() {
        for (resource in listOf("group", "run")) {
            clean()
            val attempt = bound()
            val command = command(attempt)
            val entered = CountDownLatch(1)
            val pid = AtomicInteger()
            doAnswer { invocation ->
                pid.set(backendPid())
                entered.countDown()
                invocation.callRealMethod()
            }.`when`(AopTestUtils.getUltimateTargetObject<NaraRangeWriteFenceService>(fence))
                .beginForRun(command.collectionRunId, command.rangeOwnership)
            blockedWrite(
                lock = {
                    if (resource == "group") {
                        jdbc.queryForList("SELECT source_operation FROM nara_range_collection_group_guards FOR UPDATE")
                    } else {
                        jdbc.queryForList("SELECT id FROM nara_collection_runs WHERE id=? FOR UPDATE", attempt.runId)
                    }
                },
                entered = entered,
                pid = pid,
                whileBlocked = { clock.current.set(now.plusSeconds(120)) },
                write = { ingest.ingest(command) },
            )
            assertPageCounts(0)
        }
        verifyNoInteractions(dispatcher)
    }

    @Test
    fun `last fence rolls back actual raw job and metadata inserts without dispatch`() {
        val command = command(bound())
        val prepared = requireNotNull(preparation.prepare(command))
        val observed = AtomicBoolean()
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            assertPageCounts(1)
            assertThat(rawId(jobId(command))).isPositive()
            observed.set(true)
            clock.current.set(now.plusSeconds(120))
            result
        }.`when`(AopTestUtils.getUltimateTargetObject<NaraCollectionCoveragePagePort>(pages))
            .saveAcceptedPage(anyLong(), anyLong(), anyLong(), any(NaraCollectionCoveragePageMetadata::class.java) ?: prepared)

        assertFenced { ingest.ingest(command) }
        assertThat(observed).isTrue()
        assertPageCounts(0)
        verifyNoInteractions(dispatcher)
    }

    @Test
    fun `required ingress joins outer RC rollback and rejects outer RR or read only`() {
        val command = command(bound())
        tx().executeWithoutResult { outer ->
            val pid = backendPid()
            assertThat(ingest.ingest(command).duplicate).isFalse()
            assertThat(backendPid()).isEqualTo(pid)
            assertPageCounts(1)
            verifyNoInteractions(dispatcher)
            outer.setRollbackOnly()
        }
        assertPageCounts(0)
        verifyNoInteractions(dispatcher)
        for (readOnly in listOf(false, true)) {
            val transaction =
                tx().apply {
                    if (readOnly) isReadOnly = true else isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
                }
            val exception = assertThrows<MateException> { transaction.executeWithoutResult { ingest.ingest(command) } }
            assertThat(exception.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION)
            assertPageCounts(0)
        }
    }

    @Test
    fun `prepared metadata from another group or page cannot be attached to the command`() {
        val command = command(bound())
        val metadata = preparation.prepare(command)!!
        val mixed =
            listOf(
                metadata.copy(group = NaraCollectionCoverageGroup(group.sourceOperation, NaraBidNoticeQueryType.CHANGED_AT)),
                metadata.copy(requestPage = 2),
            )
        for (wrong in mixed) {
            assertInvalid { ingressFinalizer.ingestPrepared(command, wrong) }
            assertPageCounts(0)
        }
        verifyNoInteractions(dispatcher)
    }

    private fun command(attempt: NaraRangeAttemptResult?): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            "NARA",
            group.sourceOperation,
            SourceCollectionMode.BACKFILL,
            UUID.randomUUID().toString(),
            params(
                start = attempt?.coveragePlan?.windowStart ?: now.minusSeconds(3600),
                end =
                    attempt?.coveragePlan?.windowEndExclusive ?: now.minusSeconds(1800),
            ),
            json.readTree("""{"response":{"header":{"resultCode":"03"}}}"""),
            now.atOffset(ZoneOffset.UTC),
            attempt?.runId,
            if (attempt == null) null else NaraCollectionRunOperation.BID_NOTICE_LIST,
            rangeOwnership = attempt?.let(::ownership),
        )

    private fun ownership(attempt: NaraRangeAttemptResult): NaraRangeWriteOwnership =
        NaraRangeWriteOwnership(attempt.attemptId, attempt.runId!!, attempt.claim!!.claimKey, attempt.claim!!.generation)

    private fun params(
        start: Instant = now.minusSeconds(3600),
        end: Instant = now.minusSeconds(1800),
        page: Int = 1,
        pageSize: Int = 100,
        queryType: String = "1",
    ) = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneId.of("Asia/Seoul")).let { format ->
        json.readTree(
            """{"inqryDiv":"$queryType","pageNo":$page,"numOfRows":$pageSize,"inqryBgnDt":"${format.format(
                start,
            )}","inqryEndDt":"${format.format(end.minusSeconds(60))}"}""",
        )
    }

    private fun jobId(command: BidNoticeListSourcePayloadIngestCommand): Long =
        jdbc.queryForObject(
            "SELECT id FROM nara_source_payload_processing_jobs WHERE request_key=?",
            Long::class.java,
            command.requestKey,
        )!!

    private fun assertPageCounts(expected: Int) {
        for (table in listOf("nara_source_payload_processing_jobs", "bid_notice_source_payloads", "nara_collection_coverage_pages")) {
            assertThat(count(table)).describedAs("rows in %s", table).isEqualTo(expected)
        }
    }

    private fun assertInvalid(action: () -> Unit) {
        assertThat(assertThrows<MateException> { action() }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }
}
