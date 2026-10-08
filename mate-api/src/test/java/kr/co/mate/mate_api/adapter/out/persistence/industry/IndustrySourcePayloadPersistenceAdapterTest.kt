package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.application.service.industry.sourcepayload.IndustrySourcePayloadIntegrationFixture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException

class IndustrySourcePayloadPersistenceAdapterTest : IndustrySourcePayloadIntegrationFixture() {
    @Test
    fun rawEvidence_isImmutableAndCurrentJobOwnsStatus() {
        val id = process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        assertThat(query.get(id).status).isEqualTo("PROCESSED")
        assertThat(
            count("SELECT count(*) FROM information_schema.columns WHERE table_name='industry_source_payloads' AND column_name='status'"),
        ).isZero()
        assertThatThrownBy {
            jdbc.update("UPDATE industry_source_payloads SET fetched_at=now() WHERE id=?", id)
        }.isInstanceOf(DataAccessException::class.java)
        assertThatThrownBy {
            jdbc.update(
                "DELETE FROM industry_source_payloads WHERE id=?",
                id,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThat(query.get(id).insertedMasterCount).isEqualTo(1)
    }

    @Test
    fun currentPointer_cannotReferToAnotherPayloadAttempt() {
        val first = process(command("""[{"indstrytyCd":"M260A","indstrytyNm":"A"}]"""))
        val second = process(command("""[{"indstrytyCd":"M260B","indstrytyNm":"B"}]"""))
        assertThatThrownBy {
            jdbc.update(
                "UPDATE industry_source_payloads SET current_processing_job_id=? WHERE id=?",
                query.get(second).processingJobId,
                first,
            )
        }.isInstanceOf(DataAccessException::class.java)
        assertThat(query.get(first).processingJobId).isNotEqualTo(query.get(second).processingJobId)
    }
}
