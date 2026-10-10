package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadReprocessCommand
import kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob.NaraSourcePayloadJobRecoveryUseCase
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.util.UUID

@ExtendWith(OutputCaptureExtension::class)
class IndustrySourcePayloadLegacyRecoveryIntegrationTest : IndustrySourcePayloadIntegrationFixture() {
    @Autowired private lateinit var recovery: NaraSourcePayloadJobRecoveryUseCase

    @Test
    fun legacyReceived_recoveryFailsWithoutInventingResultsAndExplicitAttemptPreservesEvidence(output: CapturedOutput) {
        val id = legacyReceived()
        val before = evidence(id)
        val legacy = query.get(id)
        assertThat(legacy.status).isEqualTo("RECEIVED")
        assertThat(legacy.resultCountsKnown).isFalse()
        clearInvocations(dispatcher)
        assertThat(recovery.recover().submittedCount).isEqualTo(1)
        verify(dispatcher).dispatch(legacy.processingJobId)
        coordinator.process(legacy.processingJobId)

        val failed = query.get(id)
        assertThat(failed.status).isEqualTo("FAILED")
        assertThat(failed.succeededItemCount).isZero()
        assertThat(failed.resultCountsKnown).isFalse()
        assertThat(failed.savedMasterItemCount).isNull()
        assertThat(failed.deferredRelationItemCount).isNull()
        assertThat(query.failures(id, legacy.processingJobId, null, 50).items).isEmpty()
        assertThat(count("SELECT count(*) FROM industries WHERE code='M260LEGACY'")).isZero()
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
        val oldJob = jdbc.queryForMap("SELECT * FROM nara_source_payload_processing_jobs WHERE id=?", legacy.processingJobId)
        assertThat(oldJob["error_message"]).isEqualTo("INDUSTRY_PROCESSING_PERMANENT_FAILURE")
        assertThat(oldJob["processing_attempt_count"]).isEqualTo(1)
        assertThat(recovery.recover().submittedCount).isZero()

        val request = IndustrySourcePayloadReprocessCommand(id, UUID.randomUUID(), legacy.processingJobId)
        val retry = reprocess.reprocess(request)
        coordinator.process(retry.processingJobId)
        val result = query.get(id)
        assertThat(result.status).isEqualTo("PROCESSED")
        assertThat(result.savedMasterItemCount).isEqualTo(1)
        assertThat(result.processingJobId).isNotEqualTo(legacy.processingJobId)
        assertThat(reprocess.reprocess(request).processingJobId).isEqualTo(result.processingJobId)
        assertThat(evidence(id)).isEqualTo(before)
        assertThat(
            jdbc.queryForMap("SELECT * FROM nara_source_payload_processing_jobs WHERE id=?", legacy.processingJobId),
        ).isEqualTo(oldJob)
        assertThat(
            jdbc.queryForList(
                "SELECT parser_contract_version FROM industry_source_payload_job_links WHERE source_payload_id=? ORDER BY processing_job_id",
                String::class.java,
                id,
            ),
        ).containsExactly("legacy-unversioned", "industry-master-v2")
        assertThat(
            jdbc.queryForObject("SELECT source_fetched_at FROM industries WHERE code='M260LEGACY'", java.time.OffsetDateTime::class.java),
        ).isEqualTo(java.time.OffsetDateTime.parse("2020-01-02T03:04:05Z"))
        assertThat(count("SELECT count(*) FROM industry_inclusion_relations")).isZero()
        assertThat(output.all).doesNotContain("SYNTHETIC_LEGACY_PRIVATE_RAW")
    }

    @Test
    fun legacyRecovery_withPriorEmptySetMarkerStillRejectsExplicitAttempt() {
        val id = legacyReceived()
        jdbc.update("INSERT INTO industries(code,name) VALUES ('M260LEGACY','historical master')")
        jdbc.update(
            """INSERT INTO industry_inclusion_relation_sync_versions(source_industry_id,source_payload_id,relation_count)
            SELECT id,?,0 FROM industries WHERE code='M260LEGACY'""",
            id,
        )
        val before = evidence(id)
        val markers = jdbc.queryForList("SELECT * FROM industry_inclusion_relation_sync_versions")
        val job = query.get(id).processingJobId
        coordinator.process(job)
        assertThat(query.get(id).status).isEqualTo("FAILED")
        assertThatThrownBy { reprocess.reprocess(IndustrySourcePayloadReprocessCommand(id, UUID.randomUUID(), job)) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo("I013") }
        assertThat(evidence(id)).isEqualTo(before)
        assertThat(jdbc.queryForList("SELECT * FROM industry_inclusion_relation_sync_versions")).isEqualTo(markers)
        assertThat(count("SELECT count(*) FROM industry_source_payload_job_links WHERE source_payload_id=?", id)).isEqualTo(1)
        assertThat(
            jdbc.queryForObject("SELECT name FROM industries WHERE code='M260LEGACY'", String::class.java),
        ).isEqualTo("historical master")
    }

    // V127 이관 결과와 같은 구조를 만들며 trigger를 끄거나 새 파서 버전으로 가장하지 않는다.
    private fun legacyReceived(): Long =
        jdbc.queryForObject(
            """WITH j AS (
                INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,item_count)
                VALUES ('INDUSTRY_MASTER',gen_random_uuid()::text,'RECEIVED',1) RETURNING id
            ), r AS (
                INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,item_count,current_processing_job_id)
                SELECT 'NARA','getIndstrytyBaseLawrgltInfoList',gen_random_uuid()::text,'{}',?::jsonb,'2020-01-02T03:04:05Z',1,id FROM j
                RETURNING id,current_processing_job_id
            ), l AS (
                INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,created_at)
                SELECT current_processing_job_id,id,'LEGACY','legacy-unversioned',now() FROM r RETURNING source_payload_id
            ) SELECT source_payload_id FROM l""",
            Long::class.java,
            command("""[{"indstrytyCd":"M260LEGACY","indstrytyNm":"SYNTHETIC_LEGACY_PRIVATE_RAW"}]""").payloadJson.toString(),
        )!!

    private fun evidence(id: Long): Map<String, Any?> =
        jdbc.queryForMap(
            "SELECT id,request_key,request_params,payload_json,fetched_at,item_count,created_at FROM industry_source_payloads WHERE id=?",
            id,
        )
}
