package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryDiscoveryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultCompletionAndDiscoveryPersistenceTest {
    @Autowired
    private lateinit var completionStore: BidNoticeResultCompletionStore

    @Autowired
    private lateinit var discoveryPort: BidNoticeResultSummaryDiscoveryPort

    @Autowired
    private lateinit var snapshotPort: BidNoticeResultDetailTargetSnapshotPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `완료 잠금은 삭제 공고 target을 종료하고 활성 예약을 잠근 뒤 정확히 한 번 해제한다`() {
        val fixture = completionFixture()

        val reservations = completionStore.lockForCompletion(fixture.runId, NOW)

        assertThat(
            reservations,
        ).containsExactly(BidNoticeResultReservationRecord(fixture.reservationId, fixture.stateId, fixture.targetId, fixture.noticeId))
        assertThat(targetOutcome(fixture.targetId)).isEqualTo("NOTICE_DELETED")
        assertThat(assertThrows<MateException> { completionStore.validateReservationsReleased(fixture.runId) }.errorCode)
            .isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)

        completionStore.releaseReservations(reservations, NOW.plusMinutes(1))
        completionStore.validateReservationsReleased(fixture.runId)
        assertThat(
            jdbc.queryForObject(
                "SELECT released_at FROM bid_notice_result_recheck_state_reservations WHERE id = ?",
                OffsetDateTime::class.java,
                fixture.reservationId,
            ),
        ).isEqualTo(NOW.plusMinutes(1))
        assertThat(assertThrows<MateException> { completionStore.releaseReservations(reservations, NOW.plusMinutes(2)) }.errorCode)
            .isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        assertThat(completionStore.lockReservations(Long.MAX_VALUE)).isEmpty()
        completionStore.releaseReservations(emptyList(), NOW)
    }

    @Test
    fun `summary 발견은 원문 item과 결과 연결을 멱등 저장하고 다른 결과 재연결을 거부한다`() {
        val fixture = discoveryFixture()
        val command = discoveryCommand(fixture, fixture.resultId, "1")

        discoveryPort.record(command)
        discoveryPort.record(command)

        assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_result_summary_discoveries WHERE source_payload_id = ?",
                Int::class.java,
                fixture.payloadId,
            ),
        ).isEqualTo(1)
        assertThat(
            assertThrows<MateException> {
                discoveryPort.record(discoveryCommand(fixture, fixture.otherResultId, "2"))
            }.errorCode,
        ).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `summary 발견은 없는 원문 operation 불일치 및 없는 결과를 C006으로 거부한다`() {
        val fixture = discoveryFixture()
        val valid = discoveryCommand(fixture, fixture.resultId, "1")
        listOf(
            valid.copy(sourcePayloadId = Long.MAX_VALUE),
            valid.copy(sourceOperation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_THNG),
            valid.copy(resultKey = BidNoticeResultExecutionKey(fixture.noticeId, "9", "001")),
        ).forEach { invalid ->
            assertThat(assertThrows<MateException> { discoveryPort.record(invalid) }.errorCode)
                .isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `detail context는 summary Job과 발견 결과 및 source 상태를 함께 복원한다`() {
        val fixture = discoveryFixture()
        discoveryPort.record(discoveryCommand(fixture, fixture.resultId, "1"))
        jdbc.update(
            """
            INSERT INTO bid_notice_result_source_states
                (bid_result_id, source_operation, observation_status, source_version_at, content_fingerprint,
                 observed_at, last_normal_observed_at, source_payload_id)
            VALUES (?, ?, 'HAS_ROWS', ?, ?, ?, ?, ?)
            """.trimIndent(),
            fixture.resultId,
            OPENING.name,
            NOW,
            "a".repeat(64),
            NOW,
            NOW,
            fixture.payloadId,
        )
        jdbc.update(
            """
            INSERT INTO bid_notice_result_collection_targets
                (collection_run_id, target_stage, source_operation, bid_notice_id, business_type,
                 recheck_phase, selected_next_check_at, selected_base_open_at,
                 direct_request_key, expected_payload_count, outcome, resolved_at)
            VALUES (?, 'SUMMARY', ?, ?, 'CONSTRUCTION', 'OPENING_RESULT', ?, ?, ?, 1, 'SOURCE_RECEIVED', ?)
            """.trimIndent(),
            fixture.runId,
            OPENING.name,
            fixture.noticeId,
            NOW,
            NOW.minusHours(1),
            "SUMMARY-${fixture.runId}",
            NOW,
        )

        val context = requireNotNull(snapshotPort.lockContext(fixture.runId))

        assertThat(context.summaryJobStatuses).containsExactly("PROCESSED")
        assertThat(context.summaryTargets.map { it.outcome }).containsExactly("SOURCE_RECEIVED")
        assertThat(context.discoveries).hasSize(1)
        assertThat(context.discoveries.single().bidResultId).isEqualTo(fixture.resultId)
        assertThat(context.discoveries.single().sourceStates[OPENING]).isEqualTo("HAS_ROWS")
    }

    private fun completionFixture(): CompletionFixture {
        val runId = insertRun("COMPLETE")
        val noticeId = insertNotice("COMPLETE", deleted = true)
        val stateId =
            id(
                """
                INSERT INTO bid_notice_result_recheck_states
                    (bid_notice_id, phase, recheck_status, base_open_at, next_check_at)
                VALUES (?, 'OPENING_RESULT', 'ACTIVE', ?, ?) RETURNING id
                """.trimIndent(),
                noticeId,
                NOW.minusHours(1),
                NOW,
            )
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, business_type,
                     recheck_phase, selected_next_check_at, selected_base_open_at, direct_request_key, outcome)
                VALUES (?, 'SUMMARY', ?, ?, 'CONSTRUCTION', 'OPENING_RESULT', ?, ?, ?, 'PENDING') RETURNING id
                """.trimIndent(),
                runId,
                OPENING.name,
                noticeId,
                NOW,
                NOW.minusHours(1),
                "COMPLETE-TARGET-$runId",
            )
        val reservationId =
            id(
                """
                INSERT INTO bid_notice_result_recheck_state_reservations
                    (recheck_state_id, collection_run_id, target_id, bid_notice_id, target_stage,
                     state_phase, target_phase, selected_next_check_at, selected_base_open_at, reserved_at)
                VALUES (?, ?, ?, ?, 'SUMMARY', 'OPENING_RESULT', 'OPENING_RESULT', ?, ?, ?) RETURNING id
                """.trimIndent(),
                stateId,
                runId,
                targetId,
                noticeId,
                NOW,
                NOW.minusHours(1),
                NOW,
            )
        return CompletionFixture(runId, noticeId, stateId, targetId, reservationId)
    }

    private fun discoveryFixture(): DiscoveryFixture {
        val runId = insertRun("DISCOVERY")
        val noticeId = insertNotice("DISCOVERY")
        val resultId = insertResult(noticeId, "1")
        val otherResultId = insertResult(noticeId, "2")
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED') RETURNING id",
                "DISCOVERY-JOB-$runId",
                runId,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation, page_no, item_count)
                VALUES (?, ?, 'NARA', ?, 'WINDOW', 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb, ?, ?, 'BID_RESULT', 1, 1)
                RETURNING id
                """.trimIndent(),
                jobId,
                "DISCOVERY-PAYLOAD-$runId",
                OPENING.name,
                NOW,
                runId,
            )
        return DiscoveryFixture(runId, noticeId, resultId, otherResultId, payloadId)
    }

    private fun discoveryCommand(
        fixture: DiscoveryFixture,
        resultId: Long,
        classification: String,
    ) = BidNoticeResultScalarProjectionCommand.OpeningSummary(
        0,
        fixture.payloadId,
        null,
        OPENING,
        NOW,
        NOW,
        "a".repeat(64),
        BidNoticeResultExecutionKey(fixture.noticeId, classification, "001"),
        NOW,
        1,
        NaraBidResultOpeningProgress.OPENED,
        "result-$resultId",
    )

    private fun insertRun(key: String): Long {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING') RETURNING id",
                "$key-${System.nanoTime()}",
                NOW.minusHours(1),
                NOW,
            )
        jdbc.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        return runId
    }

    private fun insertNotice(
        key: String,
        deleted: Boolean = false,
    ): Long =
        id(
            "INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, deleted_at) VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL', ?) RETURNING id",
            "D-${System.nanoTime()}",
            key,
            NOW.takeIf { deleted },
        )

    private fun insertResult(
        noticeId: Long,
        classification: String,
    ): Long =
        id(
            "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, ?, '001', 'OPENED') RETURNING id",
            noticeId,
            classification,
        )

    private fun targetOutcome(targetId: Long): String =
        requireNotNull(
            jdbc.queryForObject("SELECT outcome FROM bid_notice_result_collection_targets WHERE id = ?", String::class.java, targetId),
        )

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private data class CompletionFixture(
        val runId: Long,
        val noticeId: Long,
        val stateId: Long,
        val targetId: Long,
        val reservationId: Long,
    )

    private data class DiscoveryFixture(
        val runId: Long,
        val noticeId: Long,
        val resultId: Long,
        val otherResultId: Long,
        val payloadId: Long,
    )

    private companion object {
        val NOW = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val OPENING = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
    }
}
