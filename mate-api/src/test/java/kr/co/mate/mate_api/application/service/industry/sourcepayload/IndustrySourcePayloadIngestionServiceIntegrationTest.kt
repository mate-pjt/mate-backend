package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob.NaraSourcePayloadJobRecoveryUseCase
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.core.task.TaskRejectedException
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class IndustrySourcePayloadIngestionServiceIntegrationTest : IndustrySourcePayloadIntegrationFixture() {
    @Autowired private lateinit var recovery: NaraSourcePayloadJobRecoveryUseCase

    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun rejectedSubmission_preservesCommittedJobAndRecoveryProcessesSameAttempt(output: CapturedOutput) {
        Mockito
            .doThrow(TaskRejectedException("SYNTHETIC_PRIVATE_QUEUE_DETAIL"))
            .`when`(dispatcher)
            .dispatch(Mockito.anyLong())
        val receipt = ingest.ingest(command("""[{"indstrytyCd":"M260REJECT","indstrytyNm":"SYNTHETIC_PRIVATE_NAME"}]"""))
        val jobId = requireNotNull(receipt.processingJobId)
        val rawBefore =
            jdbc.queryForMap(
                "SELECT payload_json,content_hash,fetched_at,request_key FROM industry_source_payloads WHERE id=?",
                receipt.sourcePayloadId,
            )

        assertThat(receipt.status).isEqualTo(IndustrySourcePayloadStatus.RECEIVED)
        assertThat(query.get(receipt.sourcePayloadId).status).isEqualTo("RECEIVED")
        assertThat(count("SELECT count(*) FROM industries WHERE code='M260REJECT'")).isZero()
        assertThat(
            jdbc.queryForMap(
                "SELECT status,processing_attempt_count,processing_token FROM nara_source_payload_processing_jobs WHERE id=?",
                jobId,
            ),
        ).containsEntry("status", "RECEIVED")
            .containsEntry("processing_attempt_count", 0)
            .containsEntry("processing_token", null)
        Mockito.verify(dispatcher).dispatch(jobId)
        assertThat(output.all)
            .contains("INDUSTRY_JOB_SUBMISSION_REJECTED", "jobId=$jobId")
            .doesNotContain("SYNTHETIC_PRIVATE_QUEUE_DETAIL", "SYNTHETIC_PRIVATE_NAME")

        Mockito.doNothing().`when`(dispatcher).dispatch(jobId)
        Mockito.clearInvocations(dispatcher)
        val recovered = recovery.recover()
        assertThat(recovered.candidateCount).isEqualTo(1)
        assertThat(recovered.submittedCount).isEqualTo(1)
        assertThat(recovered.submissionFailedCount).isZero()
        Mockito.verify(dispatcher).dispatch(jobId)
        assertThat(query.get(receipt.sourcePayloadId).status).isEqualTo("RECEIVED")

        coordinator.process(jobId)
        val processed = query.get(receipt.sourcePayloadId)
        assertThat(processed.processingJobId).isEqualTo(jobId)
        assertThat(processed.status).isEqualTo("PROCESSED")
        assertThat(processed.succeededItemCount).isEqualTo(1)
        assertThat(processed.failedItemCount).isZero()
        assertThat(processed.savedMasterItemCount).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industries WHERE code='M260REJECT'")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_source_payloads")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM nara_source_payload_processing_jobs")).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", receipt.sourcePayloadId))
            .isEqualTo(1)
        assertThat(
            jdbc.queryForMap(
                "SELECT payload_json,content_hash,fetched_at,request_key FROM industry_source_payloads WHERE id=?",
                receipt.sourcePayloadId,
            ),
        ).isEqualTo(rawBefore)
        assertThat(recovery.recover().submittedCount).isZero()
    }

    @Test
    fun receipt_isReceivedAndOnlyCommitDispatches() {
        val c = command("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]""")
        val receipt = ingest.ingest(c)
        assertThat(receipt.status).isEqualTo(IndustrySourcePayloadStatus.RECEIVED)
        assertThat(receipt.insertedCount).isZero()
        Mockito.verify(dispatcher).dispatch(requireNotNull(receipt.processingJobId))
        assertThat(count("SELECT count(*) FROM industries WHERE code='M260A'")).isZero()
        coordinator.process(requireNotNull(receipt.processingJobId))
        assertThat(query.get(receipt.sourcePayloadId).status).isEqualTo("PROCESSED")
        val duplicate = ingest.ingest(c.copy(fetchedAt = c.fetchedAt.plusDays(10)))
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.insertedCount).isEqualTo(1)
        assertThat(count("SELECT count(*) FROM industry_source_payloads")).isEqualTo(1)
    }

    @Test
    fun rollback_keepsNeitherJobNorRawAndDoesNotDispatch() {
        TransactionTemplate(transactions).executeWithoutResult {
            ingest.ingest(command("[]"))
            it.setRollbackOnly()
        }
        assertThat(count("SELECT count(*) FROM industry_source_payloads")).isZero()
        assertThat(count("SELECT count(*) FROM nara_source_payload_processing_jobs")).isZero()
        Mockito.verifyNoInteractions(dispatcher)
    }

    @Test
    fun duplicateDifferentBody_isConflictAndPreservesFirstEvidence() {
        val c = command("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]""")
        val first = ingest.ingest(c)
        assertThatThrownBy { ingest.ingest(c.copy(payloadJson = mapper.readTree("{}"))) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo("I006") }
        assertThat(count("SELECT count(*) FROM industry_source_payloads")).isEqualTo(1)
        coordinator.process(requireNotNull(first.processingJobId))
        assertThat(query.get(first.sourcePayloadId).status).isEqualTo("PROCESSED")
    }

    @Test
    fun concurrentDuplicate_makesOneJobAndOneRaw() {
        val c = command("[]")
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results =
                (1..2)
                    .map {
                        pool.submit<kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestResult> {
                            barrier.await(10, TimeUnit.SECONDS)
                            ingest.ingest(c)
                        }
                    }.map { it.get(20, TimeUnit.SECONDS) }
            assertThat(results.map { it.sourcePayloadId }.distinct()).hasSize(1)
            assertThat(results.count { it.duplicate }).isEqualTo(1)
            assertThat(count("SELECT count(*) FROM nara_source_payload_processing_jobs")).isEqualTo(1)
        } finally {
            pool.shutdownNow()
        }
    }
}
