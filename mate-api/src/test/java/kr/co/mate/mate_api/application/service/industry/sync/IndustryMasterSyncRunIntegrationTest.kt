package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunCommand
import kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncRunUseCase
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort
import kr.co.mate.mate_api.application.service.industry.sourcepayload.IndustrySourcePayloadIntegrationFixture
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobClaimService
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

abstract class IndustryMasterSyncIntegrationFixture : IndustrySourcePayloadIntegrationFixture() {
    @Autowired protected lateinit var completion:
        kr.co.mate.mate_api.application.port.input.industry.sync.IndustryMasterSyncCompletionUseCase

    @Autowired protected lateinit var runs: IndustryMasterSyncRunUseCase

    protected fun completeRun(runId: Long) =
        completion.complete(
            kr.co.mate.mate_api.application.port.input.industry.sync
                .IndustryMasterSyncCompletionCommand(runId, runs.get(runId).runRevision),
        )

    protected fun processedRun(
        items: String,
        total: Int,
    ): Long {
        val id = runs.register(registration(rows = total.coerceAtLeast(1))).syncRunId
        process(page(id, total = total, rows = total.coerceAtLeast(1), items = items))
        return id
    }

    protected fun registration(
        key: String = UUID.randomUUID().toString(),
        rows: Int = 2,
    ) = IndustryMasterSyncRunCommand(
        key,
        "FULL",
        1,
        rows,
        "NARA",
        "getIndstrytyBaseLawrgltInfoList",
        mapper.readTree("""{"type":"json"}"""),
    )

    protected fun page(
        run: Long,
        number: Int = 1,
        total: Int = 2,
        rows: Int = 2,
        items: String = """[{"indstrytyCd":"M260A","indstrytyNm":"A"},{"indstrytyCd":"M260B","indstrytyNm":"B"}]""",
    ): IndustrySourcePayloadIngestCommand =
        command(items).copy(
            requestKey = "NARA:getIndstrytyBaseLawrgltInfoList:syncRunId=$run:page=$number",
            requestParams = mapper.readTree("""{"pageNo":$number,"numOfRows":$rows,"type":"json","snapshotDate":"2030-01-01"}"""),
            payloadJson =
                mapper.readTree(
                    """{"response":{"header":{"resultCode":"00"},"body":{"pageNo":$number,"numOfRows":$rows,"totalCount":$total,"items":$items}}}""",
                ),
            syncRunId = run,
            pageNo = number,
        )

    protected fun assertCode(
        code: String,
        action: () -> Unit,
    ) {
        assertThatThrownBy(action).isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo(code) }
    }
}

class IndustryMasterSyncRunIntegrationTest : IndustryMasterSyncIntegrationFixture() {
    @Autowired private lateinit var runPort: IndustryMasterSyncRunPort

    @Autowired private lateinit var claim: NaraSourcePayloadJobClaimService

    @Autowired private lateinit var jobs: kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort

    @Test
    fun defaultFindById_readsIdentityWithoutLockingOrMutatingInReadonlyTransaction() {
        val command = registration(rows = 3)
        val registered = runs.register(command)
        val before = runs.get(registered.syncRunId)

        TransactionTemplate(transactions).apply { isReadOnly = true }.executeWithoutResult {
            assertThat(jdbc.queryForObject("SHOW transaction_read_only", String::class.java)).isEqualTo("on")
            val found = requireNotNull(runPort.findById(registered.syncRunId))
            assertThat(found.id).isEqualTo(registered.syncRunId)
            assertThat(found.producerRunKey).isEqualTo(command.producerRunKey)
            assertThat(found.numOfRows).isEqualTo(3)
            assertThat(found.previousAppliedRunId).isEqualTo(registered.previousAppliedRunId)
            assertThat(found.status).isEqualTo("INCOMPLETE")
            assertThat(found.totalCount).isNull()
            assertThat(found.expectedPageCount).isNull()
            assertThat(found.validationRevision).isNull()
            assertThat(runPort.findById(Long.MAX_VALUE)).isNull()
        }

        assertThat(runs.get(registered.syncRunId)).isEqualTo(before)
        assertThat(count("SELECT count(*) FROM industry_master_sync_runs")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_source_payloads")).isZero()
    }

    @Test fun revisionIncreasesAcrossRetryReclaimStaleReclaimTerminalAndExplicitRecovery() {
        val run = runs.register(registration()).syncRunId
        val receipt = ingest.ingest(page(run))
        assertThat(runs.get(run).runRevision).isEqualTo(1)
        val first = requireNotNull(claim.claim(receipt.processingJobId))
        assertThat(runs.get(run).runRevision).isEqualTo(6)
        val at = first.processingStartedAt
        assertThat(
            jobs.markRetryWait(
                kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand(
                    first.jobId,
                    first.processingToken,
                    "SYNTHETIC_SAFE_RETRY",
                    at.plusMinutes(1),
                    at,
                ),
            ),
        ).isTrue()
        assertThat(runs.get(run).runRevision).isEqualTo(7)
        assertThat(query.get(receipt.sourcePayloadId).status).isEqualTo("RETRY_WAIT")
        assertThat(runs.get(run).pendingPayloadCount).isEqualTo(1)
        val second =
            requireNotNull(
                jobs.claim(
                    kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand(
                        first.jobId,
                        UUID.randomUUID(),
                        at.plusSeconds(61),
                        at.minusMinutes(1),
                        3,
                    ),
                ),
            )
        assertThat(runs.get(run).runRevision).isEqualTo(10)
        val third =
            requireNotNull(
                jobs.claim(
                    kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand(
                        first.jobId,
                        UUID.randomUUID(),
                        at.plusSeconds(122),
                        at.plusSeconds(62),
                        3,
                    ),
                ),
            )
        assertThat(runs.get(run).runRevision).isEqualTo(14)
        assertThat(
            jobs.markFailed(
                kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand(
                    first.jobId,
                    second.processingToken,
                    "SYNTHETIC_STALE_TOKEN",
                    at.plusSeconds(123),
                ),
            ),
        ).isFalse()
        assertThat(
            jobs.markFailed(
                kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand(
                    first.jobId,
                    third.processingToken,
                    "SYNTHETIC_SAFE_FAILURE",
                    at.plusSeconds(123),
                ),
            ),
        ).isTrue()
        assertThat(runs.get(run).runRevision).isEqualTo(16)
        assertThat(runs.get(run).failedPayloadCount).isEqualTo(1)
        reprocess.reprocess(IndustrySourcePayloadReprocessCommand(receipt.sourcePayloadId, UUID.randomUUID(), first.jobId))
        assertThat(runs.get(run).runRevision).isEqualTo(17)
        assertThat(runs.get(run).pendingPayloadCount).isEqualTo(1)
        assertThat(runs.get(run).failedPayloadCount).isZero()
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links")).isEqualTo(2)
    }

    @Test fun registrationIsImmutableIdempotentAndInitialCountsAreUnknown() {
        val command = registration()
        val first = runs.register(command)
        assertThat(runs.register(command)).isEqualTo(first)
        assertThat(first.previousAppliedRunId).isNull()
        assertCode("I006") { runs.register(command.copy(numOfRows = 3)) }
        val state = runs.get(first.syncRunId)
        assertThat(state.runRevision).isZero()
        assertThat(state.sourcePayloadCount).isZero()
        assertThat(state.totalCount).isNull()
        assertThat(state.expectedPageCount).isNull()
        assertThat(state.missingPageCount).isNull()
        assertThat(state.finalUnresolvedItemCount).isNull()
        assertThat(state.addedRelationCount).isNull()
        assertThat(state.runStatus).isEqualTo("INCOMPLETE")
        assertThat(state.relationPublicationStatus).isEqualTo("WAITING_FOR_RUN")
    }

    @Test fun concurrentSameProducerRegistrationReturnsOneRun() {
        val command = registration()
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures =
                (1..2).map {
                    pool.submit<Long> {
                        barrier.await(10, TimeUnit.SECONDS)
                        runs.register(command).syncRunId
                    }
                }
            assertThat(futures.map { it.get(20, TimeUnit.SECONDS) }.toSet()).hasSize(1)
            assertThat(count("SELECT count(*) FROM industry_master_sync_runs")).isEqualTo(1)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun registrationRejectsSubsetFiltersAndNonFullScope() {
        listOf(
            registration().copy(scope = "PARTIAL"),
            registration().copy(firstPageNo = 2),
            registration().copy(numOfRows = 1000),
            registration().copy(producerRunKey = " "),
            registration().copy(requestParams = mapper.readTree("""{"type":"json","indstrytyCd":"M260A"}""")),
        ).forEach { invalid -> assertCode("I004") { runs.register(invalid) } }
        assertThat(count("SELECT count(*) FROM industry_master_sync_runs")).isZero()
    }

    @Test fun invalidFirstMetadataOrSecondPageCannotCreateRawOrMetadata() {
        val run = runs.register(registration()).syncRunId
        assertCode("I006") { ingest.ingest(page(run, number = 2, total = 4)) }
        assertCode("I004") {
            ingest.ingest(
                page(run).copy(payloadJson = mapper.readTree("""{"response":{"body":{"pageNo":1,"numOfRows":2,"totalCount":true}}}""")),
            )
        }
        assertThat(runs.get(run).totalCount).isNull()
        assertThat(count("SELECT count(*) FROM industry_source_payloads")).isZero()
        assertThat(count("SELECT count(*) FROM nara_source_payload_processing_jobs")).isZero()
        ingest.ingest(page(run, total = 3))
        assertCode("I006") { ingest.ingest(page(run, number = 2, total = 4, items = """[{"indstrytyCd":"C","indstrytyNm":"C"}]""")) }
        assertThat(runs.get(run).sourcePayloadCount).isEqualTo(1)
        assertThat(runs.get(run).missingPageCount).isEqualTo(1)
    }

    @Test fun canonicalDuplicateIgnoresObjectOrderFetchedAtAndDisplayDateButPreservesEvidence() {
        val run = runs.register(registration()).syncRunId
        val original = page(run)
        val first = ingest.ingest(original)
        val reordered =
            mapper.readTree(
                """{"response":{"body":{"items":[{"indstrytyNm":"A","indstrytyCd":"M260A"},{"indstrytyNm":"B","indstrytyCd":"M260B"}],"totalCount":2,"numOfRows":2,"pageNo":1},"header":{"resultCode":"00"}}}""",
            )
        val duplicate =
            ingest.ingest(
                original.copy(
                    payloadJson = reordered,
                    fetchedAt = original.fetchedAt.plusDays(1),
                    requestParams = mapper.readTree("""{"pageNo":1,"numOfRows":2,"type":"json","snapshotDate":"2030-01-02"}"""),
                ),
            )
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.sourcePayloadId).isEqualTo(first.sourcePayloadId)
        assertThat(duplicate.processingJobId).isEqualTo(first.processingJobId)
        assertThat(duplicate.syncRunId).isEqualTo(run)
        assertThat(duplicate.pageNo).isEqualTo(1)
        assertThat(duplicate.relationPublicationStatus).isEqualTo("WAITING_FOR_RUN")
        assertThat(jdbc.queryForObject("SELECT request_params->>'snapshotDate' FROM industry_source_payloads", String::class.java))
            .isEqualTo("2030-01-01")
        assertCode("I006") { ingest.ingest(original.copy(payloadJson = mapper.readTree("""{"changed":true}"""))) }
        assertCode("I004") {
            ingest.ingest(
                original.copy(
                    requestParams =
                        mapper.readTree(
                            """{"pageNo":1,"numOfRows":2,"type":"json","snapshotDate":"2030-01-01","industryCode":"A"}""",
                        ),
                ),
            )
        }
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links")).isEqualTo(1)
    }

    @Test fun currentCountsAndHistoryRevisionTrackInitialClaimTerminalAndReprocess() {
        val run = runs.register(registration()).syncRunId
        val first = ingest.ingest(page(run, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"},{"indstrytyNm":"MISSING"}]"""))
        assertThat(runs.get(run).runRevision).isEqualTo(1)
        coordinator.process(first.processingJobId)
        val partial = runs.get(run)
        assertThat(partial.runRevision).isEqualTo(8)
        assertThat(partial.partiallyProcessedPayloadCount).isEqualTo(1)
        assertThat(partial.failedPayloadCount).isZero()
        val next =
            reprocess.reprocess(
                IndustrySourcePayloadReprocessCommand(first.sourcePayloadId, UUID.randomUUID(), first.processingJobId),
            )
        assertThat(runs.get(run).runRevision).isEqualTo(9)
        assertThat(runs.get(run).pendingPayloadCount).isEqualTo(1)
        assertThat(runs.get(run).partiallyProcessedPayloadCount).isZero()
        assertThat(claim.claim(next.processingJobId)).isNotNull()
        assertThat(runs.get(run).runRevision).isEqualTo(14)
        assertThat(query.get(first.sourcePayloadId).status).isEqualTo("PROCESSING")
        assertThat(
            ingest.ingest(page(run, items = """[{"indstrytyCd":"M260A","indstrytyNm":"A"},{"indstrytyNm":"MISSING"}]""")).status.name,
        ).isEqualTo("RECEIVED")
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links")).isEqualTo(2)
    }

    @Test fun membershipAndFrozenMetadataCannotBeReassigned() {
        val run = runs.register(registration()).syncRunId
        ingest.ingest(page(run))
        assertThatThrownBy { jdbc.update("UPDATE industry_source_payloads SET sync_run_id=NULL,page_no=NULL,content_hash=NULL") }
            .hasStackTraceContaining("immutable")
        assertThatThrownBy { jdbc.update("UPDATE industry_master_sync_runs SET total_count=4,expected_page_count=2") }
            .hasStackTraceContaining("immutable")
        assertThatThrownBy { jdbc.update("UPDATE industry_master_sync_runs SET num_of_rows=3") }
            .hasStackTraceContaining("immutable")
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
    }
}
