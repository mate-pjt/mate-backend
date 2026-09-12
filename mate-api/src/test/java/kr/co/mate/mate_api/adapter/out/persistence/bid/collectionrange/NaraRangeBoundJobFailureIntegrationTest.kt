package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobCoordinator
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobExhaustedFailureService
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobFailureService
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobTerminalFailureHandlerRegistry
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.any
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NaraRangeBoundJobFailureIntegrationTest : NaraRangeBoundJobIntegrationSupport() {
    @Autowired private lateinit var exhausted: NaraSourcePayloadJobExhaustedFailureService

    @Autowired private lateinit var coordinator: NaraSourcePayloadJobCoordinator

    @MockitoSpyBean private lateinit var failures: NaraSourcePayloadJobFailureService

    @MockitoSpyBean private lateinit var terminalHandlers: NaraSourcePayloadJobTerminalFailureHandlerRegistry

    @MockitoSpyBean private lateinit var listHandler: BidNoticeListSourcePayloadJobHandler

    @Test
    fun `same token expiry reset and lost current pointer forbid finalize retry wait and permanent failed`() {
        for (loss in listOf("expiry", "reset", "pointer")) {
            clean()
            val attempt = bound()
            val job = accept(attempt)
            val claim = claimService.claim(job)!!
            val prepared = handler.prepare(claim)
            when (loss) {
                "expiry" -> clock.current.set(now.plusSeconds(120))
                "pointer" ->
                    jdbc.update(
                        "UPDATE nara_range_collection_targets SET status='QUEUED',current_attempt_id=NULL WHERE id=?",
                        attempt.targetId,
                    )
                "reset" ->
                    jdbc.update(
                        "INSERT INTO nara_range_collection_policy_events(event_id,source_operation,query_type," +
                            "window_start,window_end_exclusive,event_type,policy_sequence,confirmed_at) " +
                            "VALUES (?,?,'REGISTERED_AT',?,?,'ADMIN_RESUMED',1,?)",
                        UUID.randomUUID().toString(),
                        group.sourceOperation.name,
                        attempt.coveragePlan.windowStart.atOffset(ZoneOffset.UTC),
                        attempt.coveragePlan.windowEndExclusive.atOffset(ZoneOffset.UTC),
                        now.atOffset(ZoneOffset.UTC),
                    )
            }
            val before = jobState(job)
            val events = count("nara_range_collection_policy_events")
            clearInvocations(terminalHandlers)
            assertFenced { finalizer.finalize(claim, prepared) }
            for (permanent in listOf(false, true)) {
                assertFenced { failures.recordFailure(claim, IllegalStateException("test failure"), permanent) }
                assertThat(jobState(job)).isEqualTo(before)
            }
            verifyNoInteractions(terminalHandlers)
            assertThat(count("nara_range_collection_policy_events")).isEqualTo(events)
            assertThat(count("bid_notice_source_payload_failures")).isZero()
        }
    }

    @Test
    fun `retry wait obtains actual job lock and expiry during that wait leaves processing unchanged`() {
        val job = accept(bound())
        val claim = claimService.claim(job)!!
        val before = jobState(job)
        val entered = CountDownLatch(1)
        val pid = AtomicInteger()
        doAnswer { invocation ->
            pid.set(backendPid())
            entered.countDown()
            invocation.callRealMethod()
        }.`when`(jobTarget()).findClaimForUpdate(job, claim.processingToken)
        blockedWrite(
            lock = { jdbc.queryForList("SELECT id FROM nara_source_payload_processing_jobs WHERE id=? FOR UPDATE", job) },
            entered = entered,
            pid = pid,
            whileBlocked = { clock.current.set(now.plusSeconds(120)) },
            write = { failures.recordFailure(claim, IllegalStateException("retryable"), false) },
        )
        assertThat(jobState(job)).isEqualTo(before)
        assertThat(count("nara_range_collection_policy_events")).isZero()
    }

    @Test
    fun `exhausted candidate list is rechecked after completion new token or stale condition changes`() {
        for (change in listOf("completed", "new-token", "attempt-count")) {
            clean()
            val job = accept(bound())
            val claim = claimService.claim(job)!!
            makeExhausted(job)
            assertThat(jobs.findExhaustedRecoveryCandidateIds(candidateQuery())).contains(job)
            when (change) {
                "completed" ->
                    jdbc.update(
                        "UPDATE nara_source_payload_processing_jobs SET status='PROCESSED'," +
                            "processing_token=NULL,processing_started_at=NULL," +
                            "succeeded_item_count=0,failed_item_count=0,excluded_item_count=0 WHERE id=?",
                        job,
                    )
                "new-token" ->
                    jdbc.update(
                        "UPDATE nara_source_payload_processing_jobs SET processing_token=?,processing_started_at=? WHERE id=?",
                        UUID.randomUUID(),
                        now.atOffset(ZoneOffset.UTC),
                        job,
                    )
                "attempt-count" -> jdbc.update("UPDATE nara_source_payload_processing_jobs SET processing_attempt_count=1 WHERE id=?", job)
            }
            val before = jobState(job)
            clearInvocations(terminalHandlers)
            assertThat(exhausted.fail(exhaustedCommand(job))).isFalse()
            verifyNoInteractions(terminalHandlers)
            assertThat(jobState(job)).isEqualTo(before)
            assertThat(claim.rangeOwnership).isNotNull()
        }
    }

    @Test
    fun `range expiry after exhausted discovery skips terminal handler and mark`() {
        val job = accept(bound())
        claimService.claim(job)!!
        makeExhausted(job)
        assertThat(jobs.findExhaustedRecoveryCandidateIds(candidateQuery())).contains(job)
        val before = jobState(job)
        clearInvocations(terminalHandlers)
        clock.current.set(now.plusSeconds(120))
        assertFenced { exhausted.fail(exhaustedCommand(job)) }
        verifyNoInteractions(terminalHandlers)
        assertThat(jobState(job)).isEqualTo(before)
        assertThat(count("nara_range_collection_policy_events")).isZero()
    }

    @Test
    fun `exhausted mark really writes failed then final expiry rolls it back`() {
        val job = accept(bound())
        claimService.claim(job)!!
        makeExhausted(job)
        val before = jobState(job)
        val observed = AtomicBoolean()
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            assertThat(result).isEqualTo(true)
            assertThat(jobState(job)["status"]).isEqualTo("FAILED")
            observed.set(true)
            clock.current.set(now.plusSeconds(120))
            result
        }.`when`(jobTarget()).markExhaustedRecoveryCandidateFailed(
            any(NaraSourcePayloadJobExhaustedFailureCommand::class.java) ?: exhaustedCommand(job),
        )
        assertFenced { exhausted.fail(exhaustedCommand(job)) }
        assertThat(observed).isTrue()
        assertThat(jobState(job)).isEqualTo(before)
        assertThat(count("nara_range_collection_policy_events")).isZero()
    }

    @Test
    fun `coordinator does not reclassify stale finalization as a processing failure`() {
        val job = accept(bound())
        val target: BidNoticeListSourcePayloadJobHandler = AopTestUtils.getUltimateTargetObject(listHandler)
        val placeholder =
            NaraSourcePayloadJobClaimResult(
                job,
                NaraSourcePayloadType.BID_NOTICE_LIST,
                "placeholder",
                UUID.randomUUID(),
                NaraSourcePayloadJobStatus.PROCESSING,
                1,
                now.atOffset(ZoneOffset.UTC),
                0,
                null,
                null,
                null,
            )
        doAnswer { invocation ->
            val result = invocation.callRealMethod()
            clock.current.set(now.plusSeconds(120))
            result
        }.`when`(
            target,
        ).prepare(any(NaraSourcePayloadJobClaimResult::class.java) ?: placeholder)
        clearInvocations(failures)
        coordinator.process(job)
        verifyNoInteractions(failures)
        assertThat(jobState(job)["status"]).isEqualTo("PROCESSING")
        assertThat(jobState(job)["processing_attempt_count"]).isEqualTo(1)
        assertThat(count("nara_range_collection_policy_events")).isZero()
        assertThat(count("bid_notice_source_payload_failures")).isZero()
    }

    @Test
    fun `unbound missing and deleted LIST raw retain permanent failed coordinator behavior`() {
        for (deleted in listOf(false, true)) {
            clean()
            val job = accept(null)
            damageRaw(job, deleted)
            coordinator.process(job)
            assertThat(jobState(job)["status"]).isEqualTo("FAILED")
            assertThat(jobState(job)["processing_attempt_count"]).isEqualTo(1)
            assertThat(jobState(job)["error_message"] as String).contains("원문 JSON")
            assertThat(count("nara_range_collection_policy_events")).isZero()
            assertThat(count("bid_notice_source_payload_failures")).isZero()
        }
    }

    @Test
    fun `bound missing and deleted LIST raw cannot fall through to legacy failure processing`() {
        for (deleted in listOf(false, true)) {
            clean()
            val job = accept(bound())
            damageRaw(job, deleted)
            val before = jobState(job)
            assertThat(
                assertThrows<MateException> { claimService.claim(job) }.errorCode,
            ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
            assertThat(jobState(job)).isEqualTo(before)
            assertThat(count("nara_range_collection_policy_events")).isZero()
        }
    }

    private fun damageRaw(
        job: Long,
        deleted: Boolean,
    ) {
        tx().executeWithoutResult {
            if (deleted) {
                jdbc.update(
                    "UPDATE bid_notice_source_payloads SET deleted_at=? WHERE processing_job_id=?",
                    now.atOffset(ZoneOffset.UTC),
                    job,
                )
            } else {
                // V111 FK를 유지하면서 테스트 전용 metadata부터 지워 실제 missing-raw 검산까지 도달한다.
                jdbc.update("DELETE FROM nara_collection_coverage_pages WHERE processing_job_id=?", job)
                jdbc.update("DELETE FROM bid_notice_source_payloads WHERE processing_job_id=?", job)
            }
        }
    }

    private fun makeExhausted(job: Long) {
        jdbc.update(
            "UPDATE nara_source_payload_processing_jobs SET processing_attempt_count=4,processing_started_at=? WHERE id=?",
            now.minusSeconds(1200).atOffset(ZoneOffset.UTC),
            job,
        )
    }

    private fun candidateQuery() =
        NaraSourcePayloadJobRecoveryCandidateQuery(
            NaraSourcePayloadType.BID_NOTICE_LIST,
            now.atOffset(ZoneOffset.UTC),
            now.minusSeconds(600).atOffset(ZoneOffset.UTC),
            4,
            10,
        )

    private fun exhaustedCommand(job: Long) =
        NaraSourcePayloadJobExhaustedFailureCommand(
            job,
            NaraSourcePayloadType.BID_NOTICE_LIST,
            now.atOffset(ZoneOffset.UTC),
            now.minusSeconds(600).atOffset(ZoneOffset.UTC),
            4,
            "test exhausted",
        )
}
