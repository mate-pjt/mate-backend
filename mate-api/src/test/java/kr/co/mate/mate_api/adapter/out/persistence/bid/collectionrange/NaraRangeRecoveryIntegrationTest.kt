package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.adapter.input.scheduler.bid.NaraRangeRecoveryScheduler
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeDetailQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangePreviewConfirmation
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeDispatchTransactions
import kr.co.mate.mate_api.application.service.bid.collectionrange.NaraRangeRecoveryTransactions
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchAction
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeDispatchOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalFailureKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalGroupFailure
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeOperationalClosureReason
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeSelection
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@TestPropertySource(properties = ["mate.nara.range-collection.dispatch-enabled=true"])
class NaraRangeRecoveryIntegrationTest : NaraRangeBoundJobIntegrationSupport() {
    @Autowired private lateinit var recovery: NaraRangeRecoveryTransactions

    @Autowired private lateinit var dispatch: NaraRangeDispatchTransactions

    @Autowired private lateinit var terminal: NaraRangeAttemptTerminalUseCase

    @MockitoSpyBean private lateinit var recoveryPort: NaraRangeRecoveryPort

    @MockitoSpyBean private lateinit var reservations: NaraRangeReservationPort

    @MockitoBean private lateinit var scheduler: NaraRangeRecoveryScheduler

    @Test fun `queue wait does not start five minute budget and first reserve persists exact fixed deadline`() {
        val prepared = ready()
        clock.current.set(now.plusSeconds(86400))
        assertThat(recovery.advance(prepared.targetId, false)).isFalse()
        val first = dispatch.reserve(prepared.targetId)!!
        val row = dispatchRow(prepared.attemptId)
        assertThat(
            jdbc.queryForObject(
                "SELECT submission_deadline_at=CAST(? AS TIMESTAMPTZ) FROM nara_range_attempt_dispatches WHERE attempt_id=?",
                Boolean::class.java,
                minOf(prepared.queueDeadlineAt, clock.instant().plusSeconds(300)).atOffset(java.time.ZoneOffset.UTC),
                prepared.attemptId,
            ),
        ).isTrue()
        assertThat(row["post_count"]).isEqualTo(1)
        assertThat(row["get_count"]).isEqualTo(0)
        assertThat(first.action).isEqualTo(NaraRangeDispatchAction.POST)
        assertThat(first.tokenExpiresAt).isEqualTo(clock.instant().plusSeconds(30))
        assertThat(dispatch.reserve(prepared.targetId)).isNull()
        clock.current.set(clock.instant().plusSeconds(30))
        val restored = dispatch.reserve(prepared.targetId)!!
        assertThat(restored.action).isEqualTo(NaraRangeDispatchAction.GET)
        assertThat(dispatchRow(prepared.attemptId)["submission_deadline_at"]).isEqualTo(row["submission_deadline_at"])
        assertThat(dispatch.finish(first, NaraRangeDispatchOutcome.MATCHED)).isFalse()
        assertThat(dispatch.finish(restored, NaraRangeDispatchOutcome.MATCHED)).isTrue()
        assertThat(dispatchRow(prepared.attemptId)["state"]).isEqualTo("CONFIRMED")
    }

    @Test fun `post and get exhaustion closes operationally without source failure or worker receipt`() {
        val prepared = ready()
        recovery.advance(prepared.targetId, false)
        repeat(3) {
            val post = dispatch.reserve(prepared.targetId)!!
            assertThat(post.action).isEqualTo(NaraRangeDispatchAction.POST)
            dispatch.finish(post, NaraRangeDispatchOutcome.UNKNOWN)
            clock.current.set(clock.instant().plusSeconds(15))
            val get = dispatch.reserve(prepared.targetId)!!
            dispatch.finish(get, NaraRangeDispatchOutcome.NOT_FOUND)
            clock.current.set(clock.instant().plusSeconds(15))
        }
        assertThat(recovery.advance(prepared.targetId, true)).isTrue()
        assertClosed(prepared.targetId, "DISPATCH_EXHAUSTED")
        assertThat(count("nara_range_collection_policy_events")).isZero()
        assertThat(count("nara_range_attempt_terminals")).isZero()
        assertThat(count("nara_collection_runs")).isZero()
    }

    @Test fun `last in flight get receives its opportunity before finite budget closure`() {
        val prepared = ready()
        recovery.advance(prepared.targetId, false)
        dispatch.finish(dispatch.reserve(prepared.targetId)!!, NaraRangeDispatchOutcome.UNKNOWN)
        repeat(5) {
            clock.current.set(clock.instant().plusSeconds(15))
            dispatch.finish(dispatch.reserve(prepared.targetId)!!, NaraRangeDispatchOutcome.UNKNOWN)
        }
        clock.current.set(clock.instant().plusSeconds(15))
        val last = dispatch.reserve(prepared.targetId)!!
        assertThat(dispatchRow(prepared.attemptId)["get_count"]).isEqualTo(6)
        assertThat(recovery.advance(prepared.targetId, true)).isFalse()
        assertThat(dispatch.finish(last, NaraRangeDispatchOutcome.MATCHED)).isTrue()
        assertThat(count("nara_range_target_operational_closures")).isZero()
    }

    @Test fun `early claim and terminal survive late submission rejection`() {
        val prepared = ready()
        recovery.advance(prepared.targetId, false)
        val work = dispatch.reserve(prepared.targetId)!!
        val claimed =
            claim.claim(
                NaraRangeAttemptClaimCommand(
                    prepared.requestId,
                    prepared.targetId,
                    prepared.attemptId,
                    prepared.dagRunId,
                    UUID.randomUUID(),
                ),
            )
        assertThat(dispatch.finish(work, NaraRangeDispatchOutcome.REJECTED)).isFalse()
        assertThat(targetStatus(prepared.targetId)).isEqualTo("RUNNING")
        terminal.terminate(report(claimed))
        assertThat(dispatch.finish(work, NaraRangeDispatchOutcome.REJECTED)).isFalse()
        assertThat(targetStatus(prepared.targetId)).isEqualTo("RETRY_WAIT")
        assertThat(count("nara_range_target_operational_closures")).isZero()
    }

    @Test fun `lease expiry closes actual run preserving received raw and without fabricated worker report`() {
        val attempt = bound()
        val job = accept(attempt)
        clock.current.set(now.plusSeconds(120))
        assertThat(recovery.advance(attempt.targetId, true)).isTrue()
        assertClosed(attempt.targetId, "LEASE_EXPIRED")
        assertThat(
            jdbc.queryForObject("SELECT status FROM nara_collection_runs WHERE id=?", String::class.java, attempt.runId),
        ).isEqualTo("FAILED")
        assertThat(jobState(job)["status"]).isEqualTo("RECEIVED")
        assertThat(count("bid_notice_source_payloads")).isEqualTo(1)
        assertThat(count("nara_range_attempt_terminals")).isZero()
        assertThat(count("nara_range_collection_policy_events")).isZero()
        assertThat(recovery.advance(attempt.targetId, true)).isFalse()
        assertThat(count("nara_range_target_operational_closures")).isEqualTo(1)
    }

    @Test fun `retry wait creates one new full plan attempt and never extends queue deadline`() {
        val attempt = bound()
        terminal.terminate(report(attempt))
        assertThat(recovery.advance(attempt.targetId, false)).isFalse()
        assertThat(count("nara_range_collection_attempts")).isEqualTo(1)
        clock.current.set(now.plusSeconds(600))
        val before = jdbc.queryForMap("SELECT * FROM nara_range_collection_attempts WHERE id=?", attempt.attemptId)
        val barrier = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val workers =
                (1..2).map {
                    pool.submit(
                        Callable {
                            check(barrier.await(5, TimeUnit.SECONDS))
                            recovery.advance(attempt.targetId, false)
                        },
                    )
                }
            barrier.countDown()
            workers.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            pool.shutdown()
            check(pool.awaitTermination(15, TimeUnit.SECONDS))
        }
        val rows = jdbc.queryForList("SELECT * FROM nara_range_collection_attempts ORDER BY attempt_number")
        assertThat(rows).hasSize(2)
        assertThat(rows[1]["attempt_number"]).isEqualTo(2)
        listOf("request_id", "target_id", "window_start", "window_end_exclusive", "page_size", "queue_deadline_at").forEach {
            assertThat(rows[1][it]).isEqualTo(before[it])
        }
        assertThat(rows[1]["collection_run_id"]).isNull()
        assertThat(targetStatus(attempt.targetId)).isEqualTo("QUEUED")
        assertThat(count("nara_range_attempt_terminals")).isEqualTo(1)
        assertThat(count("nara_range_collection_policy_events")).isEqualTo(1)
    }

    @Test fun `fourth real failure stops automatic attempts and releases reservation`() {
        var attempt = bound()
        listOf(600L, 1800L, 7200L).forEach { delay ->
            terminal.terminate(report(attempt))
            clock.current.set(clock.instant().plusSeconds(delay))
            recovery.advance(attempt.targetId, false)
            val id =
                jdbc.queryForObject(
                    "SELECT current_attempt_id FROM nara_range_collection_targets WHERE id=?",
                    Long::class.java,
                    attempt.targetId,
                )!!
            attempt =
                claim.claim(
                    NaraRangeAttemptClaimCommand(attempt.requestId, attempt.targetId, id, "mate_range_attempt_$id", UUID.randomUUID()),
                )
        }
        terminal.terminate(report(attempt))
        clock.current.set(clock.instant().plusSeconds(86400))
        recovery.advance(attempt.targetId, false)
        assertThat(targetStatus(attempt.targetId)).isEqualTo("NEEDS_REVIEW")
        assertThat(count("nara_range_collection_attempts")).isEqualTo(4)
        assertThat(count("nara_range_collection_policy_events")).isEqualTo(4)
    }

    @Test fun `operational closure failure rolls back run status reservation and closure rows`() {
        val attempt = bound()
        clock.current.set(now.plusSeconds(1800))
        val actual = AopTestUtils.getUltimateTargetObject<NaraRangeRecoveryPort>(recoveryPort)
        Mockito
            .doAnswer { invocation ->
                invocation.callRealMethod()
                throw IllegalStateException("after actual closure SQL")
            }.`when`(actual)
            .closeOperationally(
                Mockito.any(NaraRangeAttemptTargetState::class.java) ?: dummyTarget(attempt),
                Mockito.eq(NaraRangeOperationalClosureReason.HARD_DEADLINE) ?: NaraRangeOperationalClosureReason.HARD_DEADLINE,
                Mockito.eq(now.plusSeconds(1800)) ?: now.plusSeconds(1800),
            )
        assertThrows<IllegalStateException> { recovery.advance(attempt.targetId, true) }
        assertThat(targetStatus(attempt.targetId)).isEqualTo("RUNNING")
        assertThat(
            jdbc.queryForObject("SELECT status FROM nara_collection_runs WHERE id=?", String::class.java, attempt.runId),
        ).isEqualTo("RUNNING")
        assertThat(count("nara_range_target_operational_closures")).isZero()
        assertThat(
            jdbc.queryForList(
                "SELECT reservation_status FROM nara_range_collection_target_groups WHERE target_id=?",
                String::class.java,
                attempt.targetId,
            ),
        ).hasSize(attempt.coveragePlan.expectedGroups.size).containsOnly("HELD")
    }

    @Test fun `queue expiry is rechecked after actual group lock wait before dispatch reservation`() {
        val prepared = ready()
        recovery.advance(prepared.targetId, false)
        val entered = CountDownLatch(1)
        val pid = AtomicInteger()
        val actual = AopTestUtils.getUltimateTargetObject<NaraRangeReservationPort>(reservations)
        Mockito
            .doAnswer { invocation ->
                pid.set(backendPid())
                entered.countDown()
                invocation.callRealMethod()
            }.`when`(actual)
            .lockGroups(setOf(group))
        val holderReady = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val holder =
                pool.submit(
                    Callable {
                        tx().executeWithoutResult {
                            jdbc.queryForList(
                                "SELECT * FROM nara_range_collection_group_guards WHERE source_operation=? AND query_type=? FOR UPDATE",
                                group.sourceOperation.name,
                                group.queryType.name,
                            )
                            holderReady.countDown()
                            check(release.await(20, TimeUnit.SECONDS))
                        }
                    },
                )
            check(holderReady.await(5, TimeUnit.SECONDS))
            val worker = pool.submit(Callable { dispatch.reserve(prepared.targetId) })
            check(entered.await(5, TimeUnit.SECONDS))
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
            assertThat(blocked).isTrue()
            clock.current.set(prepared.queueDeadlineAt)
            release.countDown()
            holder.get(10, TimeUnit.SECONDS)
            assertThat(worker.get(10, TimeUnit.SECONDS)).isNull()
            assertClosed(prepared.targetId, "QUEUE_EXPIRED")
            assertThat(dispatchRow(prepared.attemptId)["post_count"]).isEqualTo(0)
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(25, TimeUnit.SECONDS))
        }
    }

    @Test fun `candidate SQL returns ordered limited real IDs and excludes closed targets at expiry boundary`() {
        clock.current.set(now.plusSeconds(10))
        val first = ready()
        clock.current.set(now)
        val second = ready(3600)
        clock.current.set(now.plusSeconds(20))
        val third = ready(7200)
        val tx = TransactionTemplate(transactions)
        // 생성 ID와 서버 기준 시각 순서를 역전시켜 ID만 정렬하는 회귀도 잡는다.
        assertThat(tx.execute { recoveryPort.dueCandidates(now, 2) }).containsExactly(second.targetId, first.targetId)
        assertThat(tx.execute { recoveryPort.dueCandidates(now, 1) }).containsExactly(second.targetId)
        assertThat(tx.execute { recoveryPort.expiryCandidates(second.queueDeadlineAt.minusSeconds(1), 100) }).isEmpty()
        assertThat(tx.execute { recoveryPort.expiryCandidates(first.queueDeadlineAt, 2) })
            .containsExactly(second.targetId, first.targetId)
        clock.current.set(first.queueDeadlineAt)
        assertThat(recovery.advance(second.targetId, false)).isTrue()
        assertClosed(second.targetId, "QUEUE_EXPIRED")
        assertThat(tx.execute { recoveryPort.expiryCandidates(third.queueDeadlineAt, 100) })
            .containsExactly(first.targetId, third.targetId)
        for (limit in listOf(0, 101)) {
            assertThrows<IllegalArgumentException> { tx.execute { recoveryPort.dueCandidates(now, limit) } }
            assertThrows<IllegalArgumentException> { tx.execute { recoveryPort.expiryCandidates(now, limit) } }
        }
    }

    private fun ready(earlierSeconds: Long = 0): NaraRangeAttemptResult {
        val selection = NaraRangeSelection(now.minusSeconds(3600 + earlierSeconds), now.minusSeconds(1800 + earlierSeconds), setOf(group))
        val p = preview.preview(NaraRangePreviewCommand(selection, NaraRangeRequestMode.FORCE, 100))
        val r =
            create.create(
                NaraRangeCreateCommand(
                    UUID.randomUUID().toString(),
                    selection,
                    NaraRangeRequestMode.FORCE,
                    100,
                    "recovery test",
                    true,
                    NaraRangePreviewConfirmation(p.previewedAt, p.plan.stateFingerprint),
                    "recovery-test",
                ),
            )
        val t =
            query
                .find(NaraRangeDetailQuery(r.requestId))
                .targets.items
                .single()
        return prepare.prepare(NaraRangeAttemptPrepareCommand(t.targetId))
    }

    private fun report(attempt: NaraRangeAttemptResult) =
        NaraRangeAttemptTerminalCommand(
            attempt.requestId,
            attempt.targetId,
            NaraRangeWriteOwnership(attempt.attemptId, attempt.runId!!, attempt.claim!!.claimKey, attempt.claim!!.generation),
            NaraRangeTerminalOutcome.FAILED,
            listOf(NaraRangeFinalGroupFailure(group, NaraRangeFinalFailureKind.SOURCE_RETRIES_EXHAUSTED)),
        )

    private fun dispatchRow(id: Long) = jdbc.queryForMap("SELECT * FROM nara_range_attempt_dispatches WHERE attempt_id=?", id)

    private fun targetStatus(id: Long) =
        jdbc.queryForObject("SELECT status FROM nara_range_collection_targets WHERE id=?", String::class.java, id)

    private fun assertClosed(
        id: Long,
        reason: String,
    ) {
        assertThat(targetStatus(id)).isEqualTo("NEEDS_REVIEW")
        assertThat(
            jdbc.queryForObject("SELECT reason FROM nara_range_target_operational_closures WHERE target_id=?", String::class.java, id),
        ).isEqualTo(reason)
        assertThat(
            jdbc.queryForList(
                "SELECT reservation_status FROM nara_range_collection_target_groups WHERE target_id=?",
                String::class.java,
                id,
            ),
        ).containsOnly("RELEASED")
    }

    private fun dummyTarget(a: NaraRangeAttemptResult) =
        NaraRangeAttemptTargetState(
            NaraRangeAttemptTargetIdentity(a.requestId, a.targetId, a.coveragePlan, a.queueDeadlineAt),
            NaraRangeTargetStatus.RUNNING,
            a.attemptId,
            true,
        )
}
