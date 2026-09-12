package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptTerminalPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationCompleteSaveCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageCheck
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalFailureKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalGroupFailure
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class NaraRangeAttemptTerminalIntegrationTest : NaraRangeBoundJobIntegrationSupport() {
    @Autowired private lateinit var terminal: NaraRangeAttemptTerminalUseCase

    @Autowired private lateinit var readiness: NaraCollectionRunOperationReadinessUseCase

    @MockitoSpyBean private lateinit var runPort: NaraCollectionRunPort

    @MockitoSpyBean private lateinit var terminalPort: NaraRangeAttemptTerminalPort

    @Test
    fun `verified success records its own reset closes target releases reservation and replays without completing twice`() {
        val attempt = bound()
        normalize(attempt)
        val completions = AtomicInteger()
        doAnswer { invocation ->
            completions.incrementAndGet()
            invocation.callRealMethod()
        }.`when`(AopTestUtils.getUltimateTargetObject<NaraCollectionRunPort>(runPort)).completeOperation(
            Mockito.any(NaraCollectionRunOperationCompleteSaveCommand::class.java)
                ?: NaraCollectionRunOperationCompleteSaveCommand(
                    attempt.runId!!,
                    NaraCollectionRunOperation.BID_NOTICE_LIST,
                    now.atOffset(ZoneOffset.UTC),
                ),
        )
        val command = report(attempt, NaraRangeTerminalOutcome.SUCCEEDED)
        // PostgreSQL보다 정밀한 Clock도 첫 응답과 replay가 같은 저장 시각을 반환해야 한다.
        clock.current.set(now.plusNanos(123456789))
        val first = terminal.terminate(command)
        assertThat(first.replay).isFalse()
        assertThat(first.receipt.targetStatus).isEqualTo(NaraRangeTargetStatus.SUCCEEDED)
        assertThat(
            first.receipt.groups
                .single()
                .outcome,
        ).isEqualTo(NaraRangeTerminalGroupOutcome.VERIFIED)
        assertThat(
            first.receipt.groups
                .single()
                .maxConsecutiveFailureCount,
        ).isZero()
        assertThat(
            first.receipt.groups
                .single()
                .nextEligibleAt,
        ).isNull()
        assertThat(count("nara_collection_coverage_verifications")).isEqualTo(1)
        assertThat(count("nara_range_attempt_terminals")).isEqualTo(1)
        assertThat(count("nara_range_attempt_terminal_groups")).isEqualTo(1)
        assertThat(eventTypes()).containsExactly("VERIFIED_SUCCESS")
        assertTarget(attempt, "SUCCEEDED", "RELEASED")
        assertThat(
            query
                .find(NaraRangeDetailQuery(attempt.requestId))
                .targets.items
                .single()
                .status,
        ).isEqualTo(NaraRangeTargetStatus.SUCCEEDED)
        assertThat(query.find(NaraRangeDetailQuery(attempt.requestId)).request.activeTargetCount).isZero()
        assertThat(completions).hasValue(1)
        val publicationCount = count("bid_notice_user_publications")
        val stored = receiptRows()

        clock.current.set(now.plusSeconds(3600))
        jdbc.update("UPDATE nara_range_collection_targets SET status='QUEUED',current_attempt_id=NULL WHERE id=?", attempt.targetId)
        val replay = terminal.terminate(command)
        assertThat(replay.replay).isTrue()
        assertThat(replay.receipt).isEqualTo(first.receipt)
        assertThat(receiptRows()).isEqualTo(stored)
        assertThat(completions).hasValue(1)
        assertThat(eventTypes()).containsExactly("VERIFIED_SUCCESS")
        assertThat(count("bid_notice_user_publications")).isEqualTo(publicationCount)
    }

    @Test
    fun `source failure replay preserves original backoff and never increments failure history`() {
        val attempt = bound()
        val command = report(attempt, NaraRangeTerminalOutcome.FAILED, NaraRangeFinalFailureKind.SOURCE_RETRIES_EXHAUSTED)
        val first = terminal.terminate(command)
        val groupResult = first.receipt.groups.single()
        assertThat(groupResult.outcome).isEqualTo(NaraRangeTerminalGroupOutcome.SOURCE_FAILED)
        assertThat(groupResult.maxConsecutiveFailureCount).isEqualTo(1)
        assertThat(groupResult.nextEligibleAt).isEqualTo(first.receipt.terminalAt.plusSeconds(600))
        assertTarget(attempt, "RETRY_WAIT", "HELD")
        assertThat(query.find(NaraRangeDetailQuery(attempt.requestId)).request.activeTargetCount).isEqualTo(1)
        val stored = receiptRows()
        clock.current.set(now.plusSeconds(3600))
        val replay = terminal.terminate(command)
        assertThat(replay.replay).isTrue()
        assertThat(replay.receipt).isEqualTo(first.receipt)
        assertThat(receiptRows()).isEqualTo(stored)
        assertThat(eventTypes()).containsExactly("FAILED")
        assertThat(
            jdbc.queryForObject(
                "SELECT policy_sequence FROM nara_range_collection_group_guards " +
                    "WHERE source_operation=? AND query_type='REGISTERED_AT'",
                Long::class.java,
                group.sourceOperation.name,
            ),
        ).isEqualTo(1L)

        for (changed in listOf(
            command.copy(outcome = NaraRangeTerminalOutcome.SUCCEEDED, failedGroups = emptyList()),
            command.copy(failedGroups = listOf(NaraRangeFinalGroupFailure(group, NaraRangeFinalFailureKind.NORMALIZATION_FAILED))),
            command.copy(ownership = command.ownership.copy(claimKey = UUID.randomUUID())),
        )) {
            assertThat(
                assertThrows<MateException> { terminal.terminate(changed) }.errorCode,
            ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
            assertThat(receiptRows()).isEqualTo(stored)
            assertThat(eventTypes()).containsExactly("FAILED")
        }
    }

    @Test
    fun `failed report for entirely verified work rolls back fail publication and partial certificates`() {
        val attempt = bound()
        normalize(attempt)
        assertThat(
            assertThrows<MateException> {
                terminal.terminate(report(attempt, NaraRangeTerminalOutcome.FAILED))
            }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        assertRun(attempt, "RUNNING", "PENDING")
        assertTarget(attempt, "RUNNING", "HELD")
        assertThat(count("nara_collection_coverage_verifications")).isZero()
        assertThat(receiptRows()).isEmpty()
        assertThat(eventTypes()).isEmpty()
    }

    @Test
    fun `unreported pending work becomes unconfirmed review without adding a source failure`() {
        val attempt = bound()
        val job = accept(attempt)
        val before = jobState(job)
        val result = terminal.terminate(report(attempt, NaraRangeTerminalOutcome.FAILED))
        assertThat(
            result.receipt.groups
                .single()
                .outcome,
        ).isEqualTo(NaraRangeTerminalGroupOutcome.UNCONFIRMED)
        assertThat(
            result.receipt.groups
                .single()
                .maxConsecutiveFailureCount,
        ).isZero()
        assertThat(
            result.receipt.groups
                .single()
                .nextEligibleAt,
        ).isNull()
        assertTarget(attempt, "NEEDS_REVIEW", "RELEASED")
        assertThat(eventTypes()).isEmpty()
        assertThat(jobState(job)).isEqualTo(before)
        assertThat(count("nara_collection_coverage_verifications")).isZero()
    }

    @Test
    fun `actual complete query and partial normalized failure count as normalization failure`() {
        val attempt = bound()
        val job = normalize(attempt, noticePayload(includeFailure = true))
        assertThat(jobState(job)["status"]).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(count("bid_notice_source_payload_failures")).isEqualTo(1)
        val ready =
            readiness.getReadiness(
                NaraCollectionRunOperationReadinessQuery(attempt.runId!!, NaraCollectionRunOperation.BID_NOTICE_LIST),
            )
        assertThat(ready.coverage!!.queryProof).isEqualTo(NaraCollectionCoverageCheck.COMPLETE)
        assertThat(ready.coverage.normalization).isEqualTo(NaraCollectionCoverageCheck.INVALID)
        val result = terminal.terminate(report(attempt, NaraRangeTerminalOutcome.FAILED, NaraRangeFinalFailureKind.NORMALIZATION_FAILED))
        assertThat(
            result.receipt.groups
                .single()
                .outcome,
        ).isEqualTo(NaraRangeTerminalGroupOutcome.NORMALIZATION_FAILED)
        assertThat(
            result.receipt.groups
                .single()
                .maxConsecutiveFailureCount,
        ).isEqualTo(1)
        assertTarget(attempt, "RETRY_WAIT", "HELD")
        assertThat(eventTypes()).containsExactly("FAILED")
        assertThat(count("nara_collection_coverage_verifications")).isZero()
    }

    @Test
    fun `source error job failed is not sufficient normalization proof and unreported result is unconfirmed`() {
        val attempt = bound()
        val job = normalize(attempt, """{"response":{"header":{"resultCode":"99"},"body":{"items":[]}}}""")
        assertThat(jobState(job)["status"]).isEqualTo("FAILED")
        assertThat(count("bid_notice_source_payload_failures")).isZero()
        assertThrows<MateException> {
            terminal.terminate(report(attempt, NaraRangeTerminalOutcome.FAILED, NaraRangeFinalFailureKind.NORMALIZATION_FAILED))
        }
        assertThat(count("nara_range_attempt_terminals")).isZero()
        assertThat(eventTypes()).isEmpty()
        assertTarget(attempt, "RUNNING", "HELD")
        val result = terminal.terminate(report(attempt, NaraRangeTerminalOutcome.FAILED))
        assertThat(
            result.receipt.groups
                .single()
                .outcome,
        ).isEqualTo(NaraRangeTerminalGroupOutcome.UNCONFIRMED)
        assertThat(eventTypes()).isEmpty()
        assertTarget(attempt, "NEEDS_REVIEW", "RELEASED")
    }

    @Test
    fun `foreign reset before terminal fences even a fully normalized success`() {
        val attempt = bound()
        normalize(attempt)
        insertReset(attempt)
        assertFenced { terminal.terminate(report(attempt, NaraRangeTerminalOutcome.SUCCEEDED)) }
        assertThat(count("nara_range_attempt_terminals")).isZero()
        assertThat(count("nara_collection_coverage_verifications")).isZero()
        assertThat(eventTypes()).containsExactly("ADMIN_RESUMED")
        assertTarget(attempt, "RUNNING", "HELD")
    }

    @Test
    fun `lease hard deadline and foreign reset after receipt insert roll back success and own reset together`() {
        for (loss in listOf("lease", "hard", "foreign-reset")) {
            clean()
            val attempt = bound()
            val job = normalize(attempt)
            val before = jobState(job)
            val command = report(attempt, NaraRangeTerminalOutcome.SUCCEEDED)
            val observed = AtomicBoolean()
            doAnswer { invocation ->
                val actual = invocation.callRealMethod()
                assertThat(count("nara_range_attempt_terminals")).isEqualTo(1)
                assertThat(count("nara_range_attempt_terminal_groups")).isEqualTo(1)
                assertThat(count("nara_collection_coverage_verifications")).isEqualTo(1)
                assertThat(eventTypes()).containsExactly("VERIFIED_SUCCESS")
                assertTarget(attempt, "SUCCEEDED", "RELEASED")
                assertRun(attempt, "COMPLETED")
                observed.set(true)
                when (loss) {
                    "lease" -> clock.current.set(now.plusSeconds(120))
                    "hard" -> clock.current.set(now.plusSeconds(1800))
                    "foreign-reset" -> insertReset(attempt)
                }
                actual
            }.`when`(AopTestUtils.getUltimateTargetObject<NaraRangeAttemptTerminalPort>(terminalPort)).saveReceipt(
                Mockito.any(NaraRangeAttemptTerminal::class.java) ?: placeholderReceipt(command),
            )
            assertFenced { terminal.terminate(command) }
            assertThat(observed).isTrue()
            assertThat(count("nara_range_attempt_terminals")).isZero()
            assertThat(count("nara_range_attempt_terminal_groups")).isZero()
            assertThat(count("nara_collection_coverage_verifications")).isZero()
            assertThat(eventTypes()).isEmpty()
            assertTarget(attempt, "RUNNING", "HELD")
            assertRun(attempt, "RUNNING", "PENDING")
            assertThat(jobState(job)).isEqualTo(before)
            assertThat(
                jdbc.queryForObject(
                    "SELECT policy_sequence FROM nara_range_collection_group_guards " +
                        "WHERE source_operation=? AND query_type='REGISTERED_AT'",
                    Long::class.java,
                    group.sourceOperation.name,
                ),
            ).isZero()
        }
    }

    @Test
    fun `failure receipt and policy increment roll back when last lease check fails`() {
        val attempt = bound()
        val command = report(attempt, NaraRangeTerminalOutcome.FAILED, NaraRangeFinalFailureKind.SOURCE_RETRIES_EXHAUSTED)
        val observed = AtomicBoolean()
        doAnswer { invocation ->
            val actual = invocation.callRealMethod()
            assertThat(count("nara_range_attempt_terminals")).isEqualTo(1)
            assertThat(count("nara_range_attempt_terminal_groups")).isEqualTo(1)
            assertThat(eventTypes()).containsExactly("FAILED")
            assertTarget(attempt, "RETRY_WAIT", "HELD")
            assertRun(attempt, "FAILED")
            observed.set(true)
            clock.current.set(now.plusSeconds(120))
            actual
        }.`when`(AopTestUtils.getUltimateTargetObject<NaraRangeAttemptTerminalPort>(terminalPort)).saveReceipt(
            Mockito.any(NaraRangeAttemptTerminal::class.java) ?: placeholderReceipt(command),
        )
        assertFenced { terminal.terminate(command) }
        assertThat(observed).isTrue()
        assertThat(receiptRows()).isEmpty()
        assertThat(eventTypes()).isEmpty()
        assertTarget(attempt, "RUNNING", "HELD")
        assertRun(attempt, "RUNNING", "PENDING")
    }

    private fun placeholderReceipt(command: NaraRangeAttemptTerminalCommand) =
        NaraRangeAttemptTerminal(
            command.requestId,
            command.targetId,
            command.ownership,
            command.outcome,
            command.failedGroups,
            now,
            NaraRangeTargetStatus.SUCCEEDED,
            emptyList(),
        )

    private fun assertRun(
        attempt: NaraRangeAttemptResult,
        runStatus: String,
        operationStatus: String = runStatus,
    ) {
        assertThat(
            jdbc.queryForObject("SELECT status FROM nara_collection_runs WHERE id=?", String::class.java, attempt.runId),
        ).isEqualTo(runStatus)
        assertThat(
            jdbc.queryForObject(
                "SELECT status FROM nara_collection_run_operations WHERE collection_run_id=?",
                String::class.java,
                attempt.runId,
            ),
        ).isEqualTo(operationStatus)
    }

    private fun normalize(
        attempt: NaraRangeAttemptResult,
        payload: String = """{"response":{"header":{"resultCode":"03"}}}""",
    ): Long {
        val job = accept(attempt, payload)
        val claim = claimService.claim(job)!!
        assertThat(finalizer.finalize(claim, handler.prepare(claim))).isTrue()
        return job
    }

    private fun report(
        attempt: NaraRangeAttemptResult,
        outcome: NaraRangeTerminalOutcome,
        failure: NaraRangeFinalFailureKind? = null,
    ) = NaraRangeAttemptTerminalCommand(
        attempt.requestId,
        attempt.targetId,
        NaraRangeWriteOwnership(attempt.attemptId, attempt.runId!!, attempt.claim!!.claimKey, attempt.claim!!.generation),
        outcome,
        failure?.let { listOf(NaraRangeFinalGroupFailure(group, it)) } ?: emptyList(),
    )

    private fun assertTarget(
        attempt: NaraRangeAttemptResult,
        status: String,
        reservation: String,
    ) {
        assertThat(
            jdbc.queryForObject("SELECT status FROM nara_range_collection_targets WHERE id=?", String::class.java, attempt.targetId),
        ).isEqualTo(status)
        assertThat(
            jdbc.queryForObject(
                "SELECT reservation_status FROM nara_range_collection_target_groups WHERE target_id=?",
                String::class.java,
                attempt.targetId,
            ),
        ).isEqualTo(reservation)
    }

    private fun eventTypes(): List<String> =
        jdbc.queryForList("SELECT event_type FROM nara_range_collection_policy_events ORDER BY policy_sequence", String::class.java)

    private fun receiptRows(): List<Map<String, Any?>> =
        jdbc.queryForList("SELECT * FROM nara_range_attempt_terminals ORDER BY attempt_id") +
            jdbc.queryForList("SELECT * FROM nara_range_attempt_terminal_groups ORDER BY attempt_id,ordinal")

    private fun insertReset(attempt: NaraRangeAttemptResult) {
        val sequence =
            jdbc.queryForObject(
                "UPDATE nara_range_collection_group_guards SET policy_sequence=policy_sequence+1 " +
                    "WHERE source_operation=? AND query_type='REGISTERED_AT' RETURNING policy_sequence",
                Long::class.java,
                group.sourceOperation.name,
            )!!
        jdbc.update(
            "INSERT INTO nara_range_collection_policy_events(event_id,source_operation,query_type,window_start," +
                "window_end_exclusive,event_type,policy_sequence,confirmed_at) VALUES (?,?,'REGISTERED_AT',?,?,'ADMIN_RESUMED',?,?)",
            UUID.randomUUID().toString(),
            group.sourceOperation.name,
            attempt.coveragePlan.windowStart.atOffset(ZoneOffset.UTC),
            attempt.coveragePlan.windowEndExclusive.atOffset(ZoneOffset.UTC),
            sequence,
            now.atOffset(ZoneOffset.UTC),
        )
    }
}
