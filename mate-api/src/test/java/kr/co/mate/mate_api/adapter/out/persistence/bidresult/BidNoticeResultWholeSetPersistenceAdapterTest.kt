package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultWholeSetPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetFinalizeResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultWholeSetPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeResultWholeSetPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    @DisplayName("기대 page가 아직 모두 도착하지 않았으면 WAITING이다")
    fun finalizeIfReady_missingExpectedPage_returnsWaiting() {
        val fixture = fixture(expectedPages = 2, jobStatus = "PROCESSED")

        val result = port.finalizeIfReady(command(fixture.targetId))

        assertThat(result.decision).isEqualTo(BidNoticeResultWholeSetFinalizeResult.WAITING)
        assertThat(result.completedResultIds).isEmpty()
        assertThat(activeParticipants(fixture.resultId)).isEmpty()
    }

    @Test
    @DisplayName("page Job이 실패했으면 정상 page를 연쇄 실패시키지 않고 BLOCKED_BY_PAGE_FAILURE다")
    fun finalizeIfReady_failedPage_returnsBlockedByPageFailure() {
        val fixture = fixture(expectedPages = 1, jobStatus = "FAILED", succeededCount = 0, failedCount = 2)

        val result = port.finalizeIfReady(command(fixture.targetId))

        assertThat(result.decision).isEqualTo(BidNoticeResultWholeSetFinalizeResult.BLOCKED_BY_PAGE_FAILURE)
        assertThat(result.completedResultIds).isEmpty()
        assertThat(activeParticipants(fixture.resultId)).isEmpty()
    }

    @Test
    @DisplayName("완결된 참여업체 staging은 page와 item 증거 순으로 전체 교체한다")
    fun finalizeIfReady_completeParticipantSet_replacesInStableEvidenceOrder() {
        val fixture = fixture(expectedPages = 1, jobStatus = "PROCESSED")
        insertParticipantStaging(fixture, itemIndex = 1, name = "두 번째")
        insertParticipantStaging(fixture, itemIndex = 0, name = "첫 번째")

        val result = port.finalizeIfReady(command(fixture.targetId))

        assertThat(result.decision).isEqualTo(BidNoticeResultWholeSetFinalizeResult.APPLIED)
        assertThat(result.completedResultIds).isEmpty()
        assertThat(activeParticipants(fixture.resultId)).containsExactly("첫 번째", "두 번째")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT content_fingerprint FROM bid_notice_result_source_states WHERE bid_result_id = ? AND deleted_at IS NULL",
                String::class.java,
                fixture.resultId,
            ),
        ).matches("[0-9a-f]{64}")
    }

    @Test
    @DisplayName("같은 whole-set version의 다른 정규화 결과는 영구 실패하고 기존 목록을 유지한다")
    fun finalizeIfReady_sameVersionDifferentContent_throwsPermanentAndPreservesCurrentSet() {
        val fixture = fixture(expectedPages = 1, jobStatus = "PROCESSED")
        insertParticipantStaging(fixture, itemIndex = 0, name = "기존 업체")
        assertThat(port.finalizeIfReady(command(fixture.targetId)).decision)
            .isEqualTo(BidNoticeResultWholeSetFinalizeResult.APPLIED)
        jdbcTemplate.update(
            "UPDATE bid_notice_result_participant_staging_rows SET participant_name = '변경 업체' WHERE target_id = ?",
            fixture.targetId,
        )

        assertThrows<NaraSourcePayloadJobPermanentException> { port.finalizeIfReady(command(fixture.targetId)) }
        assertThat(activeParticipants(fixture.resultId)).containsExactly("기존 업체")
    }

    @Test
    @DisplayName("정상 0건 page는 NO_ROWS로 기록하되 기존 공식 참여업체 목록을 보존한다")
    fun finalizeIfReady_singleNoRowsPage_recordsObservationAndPreservesCurrentSet() {
        val fixture =
            fixture(
                expectedPages = 1,
                jobStatus = "PROCESSED",
                succeededCount = 0,
                itemCount = 0,
                envelopeStatus = "NO_ROWS",
                totalCount = 0,
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_participants
                (bid_result_id, source_row_order, participant_name, last_source_payload_id, last_target_id, source_operation)
            VALUES (?, 1, '기존 업체', ?, ?, ?)
            """.trimIndent(),
            fixture.resultId,
            fixture.sourcePayloadId,
            fixture.targetId,
            OPERATION.name,
        )

        assertThat(port.finalizeIfReady(command(fixture.targetId)).decision)
            .isEqualTo(BidNoticeResultWholeSetFinalizeResult.APPLIED)
        assertThat(activeParticipants(fixture.resultId)).containsExactly("기존 업체")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT observation_status FROM bid_notice_result_source_states WHERE bid_result_id = ? AND source_operation = ?",
                String::class.java,
                fixture.resultId,
                OPERATION.name,
            ),
        ).isEqualTo("NO_ROWS")
    }

    private fun fixture(
        expectedPages: Int,
        jobStatus: String,
        succeededCount: Int = 2,
        failedCount: Int = 0,
        itemCount: Int = 2,
        envelopeStatus: String = "HAS_ROWS",
        totalCount: Int = 2,
    ): Fixture {
        val suffix = System.nanoTime().toString().takeLast(8)
        val runId =
            id(
                """
                INSERT INTO nara_collection_runs
                    (collection_run_key, collection_mode, window_start, window_end, status)
                VALUES (?, 'BACKFILL', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RUNNING')
                RETURNING id
                """.trimIndent(),
                "MAT67-WHOLE-$suffix",
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        val noticeId =
            id(
                """
                INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
                VALUES (?, '000', 'whole-set 테스트', 'CONSTRUCTION', 'NORMAL')
                RETURNING id
                """.trimIndent(),
                "MAT67-$suffix",
            )
        val resultId =
            id(
                """
                INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status)
                VALUES (?, '1', '001', 'OPENED')
                RETURNING id
                """.trimIndent(),
                noticeId,
            )
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                     business_type, direct_request_key, expected_payload_count, outcome, resolved_at)
                VALUES (?, 'DETAIL', ?, ?, ?, 'CONSTRUCTION', ?, ?, 'SOURCE_RECEIVED', CURRENT_TIMESTAMP)
                RETURNING id
                """.trimIndent(),
                runId,
                OPERATION.name,
                noticeId,
                resultId,
                "MAT67-DIRECT-$suffix",
                expectedPages,
            )
        val jobId =
            id(
                """
                INSERT INTO nara_source_payload_processing_jobs
                    (payload_type, request_key, collection_run_id, collection_operation, page_no, status,
                     item_count, succeeded_item_count, failed_item_count, excluded_item_count)
                VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, ?, ?, ?, ?, 0)
                RETURNING id
                """.trimIndent(),
                "MAT67-JOB-$suffix",
                runId,
                jobStatus,
                itemCount,
                succeededCount,
                failedCount,
            )
        val sourcePayloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                     page_no, collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', ?, 'BID_NOTICE', 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb,
                        CURRENT_TIMESTAMP, ?, 'BID_RESULT', 1, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                jobId,
                "MAT67-PAYLOAD-$suffix",
                OPERATION.name,
                runId,
                targetId,
                expectedPages,
                itemCount,
            )
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_source_payload_observations
                (source_payload_id, envelope_status, reported_num_of_rows, reported_total_count,
                 succeeded_item_count, failed_item_count, excluded_item_count, normalized_at)
            VALUES (?, ?, 100, ?, ?, ?, 0, CURRENT_TIMESTAMP)
            """.trimIndent(),
            sourcePayloadId,
            envelopeStatus,
            totalCount,
            succeededCount,
            failedCount,
        )
        return Fixture(targetId, resultId, noticeId, sourcePayloadId)
    }

    private fun insertParticipantStaging(
        fixture: Fixture,
        itemIndex: Int,
        name: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_participant_staging_rows
                (target_id, source_payload_id, source_operation, source_page_no, source_item_index,
                 source_version_at, bid_notice_id, bid_clsfc_no, rbid_no, participant_business_no,
                 participant_name, bid_amount)
            VALUES (?, ?, ?, 1, ?, ?, ?, '1', '001', ?, ?, 1000)
            """.trimIndent(),
            fixture.targetId,
            fixture.sourcePayloadId,
            OPERATION.name,
            itemIndex,
            Timestamp.from(OffsetDateTime.parse("2026-08-12T00:00:00Z").toInstant()),
            fixture.noticeId,
            "123456789$itemIndex",
            name,
        )
    }

    private fun activeParticipants(resultId: Long): List<String> =
        jdbcTemplate.queryForList(
            """
            SELECT participant_name
            FROM bid_notice_result_participants
            WHERE bid_result_id = ? AND deleted_at IS NULL
            ORDER BY source_row_order
            """.trimIndent(),
            String::class.java,
            resultId,
        )

    private fun command(targetId: Long) =
        BidNoticeResultWholeSetFinalizeCommand(
            targetId,
            OPERATION,
            OffsetDateTime.parse("2026-08-12T01:00:00Z"),
        )

    private fun id(
        sql: String,
        vararg args: Any,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val targetId: Long,
        val resultId: Long,
        val noticeId: Long,
        val sourcePayloadId: Long,
    )

    private companion object {
        val OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
    }
}
