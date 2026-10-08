package kr.co.mate.mate_api.adapter.out.persistence.industry

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionRelationPort
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSaveCommand
import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class IndustryInclusionRelationPersistenceAdapterTest {
    @Autowired private lateinit var port: IndustryInclusionRelationPort

    @Autowired private lateinit var jdbc: JdbcTemplate
    private val at = OffsetDateTime.parse("2026-01-01T00:00:00Z")

    @Test
    fun partialAndEmptyObservationsPreserveOtherPairsAndExactReplay() {
        source()
        val first = payload(at)
        sync(first, at, listOf(relation("B"), relation("C")))
        val second = payload(at.plusDays(1))
        val changed = sync(second, at.plusDays(1), listOf(relation("B")))
        assertThat(changed.activeRelationCount).isEqualTo(2)
        assertThat(changed.deactivatedRelationCount).isOne()
        val empty = payload(at.plusDays(2))
        assertThat(sync(empty, at.plusDays(2), emptyList()).activeRelationCount).isEqualTo(2)
        val before = rows()
        assertThat(sync(first, at, listOf(relation("B"), relation("C"))).deactivatedRelationCount).isZero()
        assertThat(sync(empty, at.plusDays(2), emptyList()).activeRelationCount).isEqualTo(2)
        assertThat(rows()).isEqualTo(before)
        assertThat(
            jdbc.queryForObject(
                "SELECT relation_count FROM industry_inclusion_relation_sync_versions WHERE source_payload_id = ?",
                Int::class.java,
                empty,
            ),
        ).isZero()
    }

    @Test
    fun latestSameNameObservationProtectsAgainstLateChangedNameAndKeepsInactiveEvidence() {
        source()
        val t1 = payload(at)
        val t3 = payload(at.plusDays(2))
        val t2 = payload(at.plusDays(1))
        sync(t1, at, listOf(relation("B", "X")))
        sync(t3, at.plusDays(2), listOf(relation("B", "X")))
        val late = sync(t2, at.plusDays(1), listOf(relation("B", "Y")))
        assertThat(late.deactivatedRelationCount).isZero()
        assertThat(late.activeRelationCount).isOne()
        assertThat(
            jdbc.queryForObject(
                """SELECT source_payload_id FROM industry_inclusion_relations
                   WHERE source_industry_id = (SELECT id FROM industries WHERE code = 'M259A') AND deleted_at IS NULL""",
                Long::class.java,
            ),
        ).isEqualTo(t3)
        val before = rows()
        assertThat(before).hasSize(3)
        assertThat(before.single { it["source_payload_id"] == t2 }["deleted_at"]).isNotNull()
        sync(t2, at.plusDays(1), listOf(relation("B", "Y")))
        assertThat(rows()).isEqualTo(before)
    }

    @Test
    fun equalTimeHigherIdWinsIndependentOfArrivalAndConflictingNameFails() {
        source()
        val low = payload(at)
        val high = payload(at)
        sync(high, at, listOf(relation("B")))
        assertThat(sync(low, at, listOf(relation("B"))).deactivatedRelationCount).isZero()
        val before = rows()
        val conflict = payload(at)
        assertThatThrownBy { sync(conflict, at, listOf(relation("B", "conflict"))) }.isInstanceOf(MateException::class.java)
        assertThat(rows()).isEqualTo(before)
        assertThat(before.single { it["deleted_at"] == null }["source_payload_id"]).isEqualTo(high)
    }

    @Test
    fun deletedOnlyPairRejectsOldAndNewObservations() {
        source()
        sync(payload(at), at, listOf(relation("B")))
        jdbc.update(
            """UPDATE industry_inclusion_relations SET deleted_at = ?
               WHERE source_industry_id = (SELECT id FROM industries WHERE code = 'M259A')""",
            at.plusDays(1),
        )
        val before = rows()
        listOf(at.minusDays(1), at.plusDays(2)).forEach { time ->
            assertThatThrownBy { sync(payload(time), time, listOf(relation("B"))) }.isInstanceOf(MateException::class.java)
        }
        assertThat(rows()).isEqualTo(before)
    }

    @Test
    fun alteredTimestampAndMarkerMismatchAreRejectedWithoutMutation() {
        source()
        val id = payload(at)
        assertThatThrownBy { sync(id, at.plusSeconds(1), listOf(relation("B"))) }.isInstanceOf(MateException::class.java)
        sync(id, at, listOf(relation("B")))
        val before = rows()
        jdbc.update("UPDATE industry_inclusion_relation_sync_versions SET relation_count = 0 WHERE source_payload_id = ?", id)
        assertThatThrownBy { sync(id, at, listOf(relation("B"))) }.isInstanceOf(MateException::class.java)
        assertThat(rows()).isEqualTo(before)
    }

    @Test
    @DisplayName("현재 채택값과 이름이 같아도 같은 수집 순간의 비활성 이력과 충돌하면 C006으로 거절한다")
    fun synchronize_equalTimeConflictWithInactiveHistory_preservesRelationsAndMarkers() {
        source()
        sync(payload(at), at, listOf(relation("B", "과거 이름")))
        sync(payload(at.plusDays(2)), at.plusDays(2), listOf(relation("B", "현재 이름")))
        val conflict = payload(at)
        val before = rows()
        val markersBefore = markers()

        assertThatThrownBy { sync(conflict, at, listOf(relation("B", "현재 이름"))) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                assertThat(it.message).contains("같은 수집 시각")
            }

        assertThat(rows()).isEqualTo(before)
        assertThat(markers()).isEqualTo(markersBefore)
    }

    @Test
    @DisplayName("같은 원문의 관계만 있고 marker가 없으면 추측하여 복구하지 않는다")
    fun synchronize_missingMarkerWithExistingRows_rejectsWithoutRepair() {
        source()
        val id = payload(at)
        sync(id, at, listOf(relation("B")))
        jdbc.update("DELETE FROM industry_inclusion_relation_sync_versions WHERE source_payload_id = ?", id)
        val before = rows()

        assertThatThrownBy { sync(id, at, listOf(relation("B"))) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                assertThat(it.message).contains("sync marker 없이")
            }

        assertThat(rows()).isEqualTo(before)
        assertThat(markers()).isEmpty()
    }

    @Test
    @DisplayName("관측 개수가 같아도 재호출의 코드나 이름이나 순번이 다르면 저장 근거를 보존하고 거절한다")
    fun synchronize_replayWithSameCountButDifferentValues_rejectsEachMismatch() {
        source()
        val id = payload(at)
        sync(id, at, listOf(relation("B")))
        val before = rows()
        val markersBefore = markers()

        listOf(relation("C"), relation("B", "변경된 이름"), relation("B").copy(sequenceNo = 2)).forEach { altered ->
            assertThatThrownBy { sync(id, at, listOf(altered)) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
                    assertThat(it.message).contains("관측 목록이 저장 내용과 다릅니다")
                }
            assertThat(rows()).isEqualTo(before)
            assertThat(markers()).isEqualTo(markersBefore)
        }
    }

    @Test
    @DisplayName("동일 순간을 다른 시간대로 표시한 새 원문은 높은 ID를 채택하고 이전 원문의 재호출은 무변경이다")
    fun synchronize_equalInstantHigherIdArrivesLast_replacesOnceAndReplaysExactly() {
        source()
        val low = payload(at)
        val sameInstant = at.withOffsetSameInstant(java.time.ZoneOffset.ofHours(9))
        val high = payload(sameInstant)
        sync(low, at, listOf(relation("B")))

        val result = sync(high, sameInstant, listOf(relation("B")))
        val before = rows()
        val markersBefore = markers()
        assertThat(result.deactivatedRelationCount).isOne()
        assertThat(result.activeRelationCount).isOne()
        assertThat(before).hasSize(2)
        assertThat(before.single { it["deleted_at"] == null }["source_payload_id"]).isEqualTo(high)

        assertThat(sync(low, at, listOf(relation("B"))).deactivatedRelationCount).isZero()
        assertThat(rows()).isEqualTo(before)
        assertThat(markers()).isEqualTo(markersBefore)
    }

    private fun markers() =
        jdbc.queryForList(
            """SELECT * FROM industry_inclusion_relation_sync_versions
               WHERE source_industry_id = (SELECT id FROM industries WHERE code = 'M259A') ORDER BY source_payload_id""",
        )

    private fun source() {
        jdbc.update("INSERT INTO industries (code, name, is_active) VALUES ('M259A', '제한 업종', FALSE)")
    }

    private fun payload(time: OffsetDateTime): Long =
        jdbc.queryForObject(
            """WITH j AS (
                INSERT INTO nara_source_payload_processing_jobs(payload_type,request_key,status,processing_attempt_count,processed_at)
                VALUES ('INDUSTRY_MASTER',gen_random_uuid()::text,'PROCESSED',1,CURRENT_TIMESTAMP) RETURNING id
            ), r AS (
                INSERT INTO industry_source_payloads(source,operation,request_key,request_params,payload_json,fetched_at,current_processing_job_id)
                SELECT 'NARA','getIndstrytyBaseLawrgltInfoList',?,'{}'::jsonb,'{}'::jsonb,?,j.id FROM j RETURNING id,current_processing_job_id
            ), l AS (
                INSERT INTO industry_source_payload_job_links(processing_job_id,source_payload_id,origin,parser_contract_version,created_at,
                    saved_master_item_count,deferred_relation_item_count,inserted_master_count,updated_master_count,skipped_deleted_master_count,skipped_stale_master_count)
                SELECT current_processing_job_id,id,'INITIAL','industry-master-v2',CURRENT_TIMESTAMP,0,0,0,0,0,0 FROM r RETURNING source_payload_id
            ) SELECT source_payload_id FROM l""",
            Long::class.java,
            "mat259-${UUID.randomUUID()}",
            time,
        )!!

    private fun relation(
        code: String,
        name: String = "허용 업종",
    ) = IndustryInclusionRelationSaveCommand(1, code, name)

    private fun sync(
        id: Long,
        time: OffsetDateTime,
        relations: List<IndustryInclusionRelationSaveCommand>,
    ) = port.synchronize(id, time, listOf(IndustryInclusionRelationSyncCommand("M259A", relations)), at.plusDays(10))

    private fun rows() =
        jdbc.queryForList(
            """SELECT * FROM industry_inclusion_relations
               WHERE source_industry_id = (SELECT id FROM industries WHERE code = 'M259A') ORDER BY id""",
        )
}
