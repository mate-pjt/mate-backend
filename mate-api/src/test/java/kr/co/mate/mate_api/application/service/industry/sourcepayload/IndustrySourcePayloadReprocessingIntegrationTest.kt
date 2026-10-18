package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class IndustrySourcePayloadReprocessingIntegrationTest : IndustrySourcePayloadIntegrationFixture() {
    @Test
    fun explicitAttempt_preservesRawFailureAndHasOneIdempotentSuccessor() {
        val id = process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"A","inclsnLcns":"[1^M260A^A^M260B^]"}]"""))
        val previous = query.get(id)
        val rawBefore = jdbc.queryForMap("SELECT payload_json,fetched_at,request_key FROM industry_source_payloads WHERE id=?", id)
        val request = IndustrySourcePayloadReprocessCommand(id, UUID.randomUUID(), previous.processingJobId)
        val first = reprocess.reprocess(request)
        val duplicate = reprocess.reprocess(request)
        assertThat(first.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(first.processingJobId).isEqualTo(duplicate.processingJobId).isNotEqualTo(previous.processingJobId)
        assertThat(first.priorProcessingJobId).isEqualTo(previous.processingJobId)
        coordinator.process(first.processingJobId)
        assertThat(query.get(id).status).isEqualTo("PARTIALLY_PROCESSED")
        assertThat(query.get(id).savedMasterItemCount).isZero()
        assertThat(query.get(id).skippedStaleMasterCount).isEqualTo(1)
        assertThat(query.failures(id, previous.processingJobId, null, 50).items).hasSize(1)
        assertThat(query.failures(id, first.processingJobId, null, 50).items).hasSize(1)
        assertThat(
            jdbc.queryForMap("SELECT payload_json,fetched_at,request_key FROM industry_source_payloads WHERE id=?", id),
        ).isEqualTo(rawBefore)
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", id)).isEqualTo(2)
        assertThatThrownBy { reprocess.reprocess(request.copy(expectedProcessingJobId = first.processingJobId)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo("I009") }
    }

    @Test
    fun concurrentDifferentKeys_onlyOneCanFollowCurrentAttempt() {
        val id = process(command("null"))
        val previous = query.get(id).processingJobId
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results =
                (1..2)
                    .map {
                        pool.submit<String> {
                            barrier.await(10, TimeUnit.SECONDS)
                            try {
                                reprocess.reprocess(IndustrySourcePayloadReprocessCommand(id, UUID.randomUUID(), previous))
                                "CREATED"
                            } catch (e: MateException) {
                                e.errorCode.code
                            }
                        }
                    }.map { it.get(20, TimeUnit.SECONDS) }
            assertThat(results).containsExactlyInAnyOrder("CREATED", "I009")
            assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", id)).isEqualTo(2)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun processedAndForeignAttempt_areRejected() {
        val id = process(command("[]"))
        assertThatThrownBy {
            reprocess.reprocess(
                IndustrySourcePayloadReprocessCommand(id, UUID.randomUUID(), query.get(id).processingJobId),
            )
        }.isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo("I010") }
        val other = process(command("null"))
        assertThatThrownBy { query.failures(id, query.get(other).processingJobId, null, 50) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo("I008") }
    }
}
