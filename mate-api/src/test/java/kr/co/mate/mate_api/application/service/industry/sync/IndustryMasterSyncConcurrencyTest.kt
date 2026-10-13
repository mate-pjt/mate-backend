package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionCommand
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class IndustryMasterSyncConcurrencyTest : IndustryMasterSyncIntegrationFixture() {
    @Autowired private lateinit var preparation: IndustryMasterSyncPreparationService

    @Autowired private lateinit var finalizer: IndustryMasterSyncCompletionFinalizer

    @Autowired private lateinit var runPort: IndustryMasterSyncRunPort

    @Test fun sameBaselineConcurrentCompletionsHaveExactlyOneWinner() {
        val first = processedRun(ITEMS, 2)
        val second = processedRun(ITEMS, 2)
        val prepared = listOf(first, second).map { preparation.prepare(runPort.snapshot(it)!!) }
        val result = race(prepared)
        assertThat(result.count { it.isSuccess }).isEqualTo(1)
        assertThat(result.mapNotNull { it.exceptionOrNull() as? MateException }.map { it.errorCode.code }).containsExactly("I012")
        assertThat(count("SELECT count(*) FROM industry_master_sync_runs WHERE status='APPLIED'")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations WHERE deleted_at IS NULL")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_source_payloads WHERE published_processing_job_id IS NOT NULL")).isEqualTo(1)
    }

    @Test fun sameRunConcurrentCompletionsReturnIdenticalStoredResult() {
        val run = processedRun(ITEMS, 2)
        val prepared = preparation.prepare(runPort.snapshot(run)!!)
        val results = race(listOf(prepared, prepared)).map { it.getOrThrow() }
        assertThat(results[0]).isEqualTo(results[1])
        assertThat(results[0].addedRelationCount).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isEqualTo(1)
    }

    @Test fun reprocessAfterPreparationRejectsOldSelectionWithoutLockingNewJob() {
        val run = processedRun(ITEMS.replace("^B]", "^]"), 2)
        val prepared = preparation.prepare(runPort.snapshot(run)!!)
        assertThat(prepared.status).isEqualTo("READY")
        val raw = prepared.pages.single()
        reprocess.reprocess(IndustrySourcePayloadReprocessCommand(raw.id, UUID.randomUUID(), raw.processingJobId))
        assertCode("I011") { finalizer.finalize(IndustryMasterSyncCompletionCommand(run, prepared.snapshot.revision), prepared) }
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
        assertThat(runs.get(run).runStatus).isEqualTo("INCOMPLETE")
    }

    @Test fun publicationWaitsForIndependentReprocessTransactionAndRejectsItsOldSelection() {
        val run = processedRun(ITEMS.replace("^B]", "^]"), 2)
        val prepared = preparation.prepare(runPort.snapshot(run)!!)
        val raw = prepared.pages.single()
        val changed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val ownerPid = AtomicInteger()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val successor =
                pool.submit<Long> {
                    TransactionTemplate(transactions).execute {
                        ownerPid.set(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!)
                        val next =
                            reprocess.reprocess(
                                IndustrySourcePayloadReprocessCommand(raw.id, UUID.randomUUID(), raw.processingJobId),
                            )
                        changed.countDown()
                        check(release.await(20, TimeUnit.SECONDS))
                        next.processingJobId
                    }!!
                }
            check(changed.await(10, TimeUnit.SECONDS))
            val publication =
                pool.submit<Result<String>> {
                    runCatching {
                        finalizer
                            .finalize(
                                IndustryMasterSyncCompletionCommand(run, prepared.snapshot.revision),
                                prepared,
                            ).runStatus
                    }
                }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            var blocked = false
            while (!blocked && System.nanoTime() < deadline) {
                blocked = jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))",
                    Boolean::class.java,
                    ownerPid.get(),
                ) == true
                if (!blocked) Thread.yield()
            }
            assertThat(blocked).isTrue()
            release.countDown()
            val nextJob = successor.get(10, TimeUnit.SECONDS)
            assertThat(publication.get(10, TimeUnit.SECONDS).exceptionOrNull()).isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode.code).isEqualTo("I011")
            }
            assertThat(query.get(raw.id).processingJobId).isEqualTo(nextJob)
            assertThat(runs.get(run).runStatus).isEqualTo("INCOMPLETE")
            assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
            assertThat(count("SELECT count(*) FROM industry_source_payloads WHERE published_processing_job_id IS NOT NULL")).isZero()
        } finally {
            release.countDown()
            pool.shutdown()
            check(pool.awaitTermination(30, TimeUnit.SECONDS))
        }
    }

    @Test fun fullAndPartialSiblingRaceHasOnePublicationAndOneBaselineConflict() {
        val full = processedRun(ITEMS, 2)
        val partial = processedRun(PARTIAL_ITEMS, 1)
        val result = race(listOf(full, partial).map { preparation.prepare(runPort.snapshot(it)!!) })
        assertThat(result.count { it.isSuccess }).isEqualTo(1)
        assertThat(result.mapNotNull { it.exceptionOrNull() as? MateException }.map { it.errorCode.code }).containsExactly("I012")
        assertThat(count("SELECT count(*) FROM industry_master_sync_runs WHERE status IN ('APPLIED','PARTIALLY_APPLIED')")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_source_payloads WHERE published_processing_job_id IS NOT NULL")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations WHERE deleted_at IS NULL")).isEqualTo(1)
    }

    @Test fun concurrentPartialCompletionWritesOneImmutableValidationAndIdenticalResults() {
        val run = processedRun(PARTIAL_ITEMS, 1)
        val prepared = preparation.prepare(runPort.snapshot(run)!!)
        val results = race(listOf(prepared, prepared)).map { it.getOrThrow() }
        assertThat(results[0]).isEqualTo(results[1])
        assertThat(results[0].runStatus).isEqualTo("PARTIALLY_APPLIED")
        assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures WHERE validation_revision IS NOT NULL")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isEqualTo(1)
    }

    @Test fun sourceOrLiveChangeAfterPreparationFailsWithoutSavingPartialValidation() {
        val run = processedRun(PARTIAL_ITEMS, 1)
        val prepared = preparation.prepare(runPort.snapshot(run)!!)
        jdbc.update("UPDATE industries SET deleted_at=now() WHERE code='M260A'")
        assertCode("I011") { finalizer.finalize(IndustryMasterSyncCompletionCommand(run, prepared.snapshot.revision), prepared) }
        assertThat(runs.get(run).runStatus).isEqualTo("INCOMPLETE")
        assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures WHERE validation_revision IS NOT NULL")).isZero()
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
    }

    @Test fun finalize_liveNameChangedAfterPreparation_rejectsWithoutOverwritingConcurrentEvidence() {
        completeRun(processedRun(ITEMS, 2))
        val run = processedRun(PARTIAL_ITEMS, 1)
        val prepared = preparation.prepare(runPort.snapshot(run)!!)
        assertThat(prepared.status).isEqualTo("READY")
        assertThat(prepared.change!!.acceptedPairCount).isEqualTo(1)
        jdbc.update("UPDATE industry_inclusion_relations SET included_industry_name='Concurrent name' WHERE deleted_at IS NULL")
        val changed = jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")

        assertCode("I011") { finalizer.finalize(IndustryMasterSyncCompletionCommand(run, prepared.snapshot.revision), prepared) }

        assertThat(jdbc.queryForList("SELECT * FROM industry_inclusion_relations ORDER BY id")).isEqualTo(changed)
        assertThat(runs.get(run).runStatus).isEqualTo("INCOMPLETE")
        assertThat(runs.get(run).acceptedRelationPairCount).isNull()
        assertThat(count("SELECT count(*) FROM industry_source_payload_item_failures WHERE validation_revision IS NOT NULL")).isZero()
        assertThat(
            count("SELECT count(*) FROM industry_source_payloads WHERE sync_run_id=? AND published_processing_job_id IS NOT NULL", run),
        ).isZero()
    }

    private fun race(
        prepared: List<IndustryMasterSyncPrepared>,
    ): List<Result<kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult>> {
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        return try {
            prepared
                .map { selected ->
                    pool.submit<Result<kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunResult>> {
                        barrier.await(10, TimeUnit.SECONDS)
                        runCatching {
                            finalizer.finalize(
                                IndustryMasterSyncCompletionCommand(selected.snapshot.run.id, selected.snapshot.revision),
                                selected,
                            )
                        }
                    }
                }.map { it.get(20, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private companion object {
        const val PARTIAL_ITEMS = """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B],[2^M260A^A^M260X^]"}]"""
        const val ITEMS = """[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^B]"},
            {"indstrytyCd":"M260B","indstrytyNm":"B"}]"""
    }
}
