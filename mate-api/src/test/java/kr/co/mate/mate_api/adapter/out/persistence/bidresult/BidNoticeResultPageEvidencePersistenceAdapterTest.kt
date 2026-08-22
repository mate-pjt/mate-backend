package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPageEvidencePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultObservationCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultPageEvidenceCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultParticipantStageCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultTerminalFailureCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultPageEvidencePersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeResultPageEvidencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private val json = JsonMapper.builder().build()

    @Test
    fun `page 증거와 실패 및 참여 staging은 원문 기준으로 멱등 저장된다`() {
        val fixture = fixture("SAVE")
        val command = evidence(fixture)

        port.save(command)
        port.save(command)

        assertThat(count("bid_notice_result_source_payload_observations", "source_payload_id", fixture.payloadId)).isEqualTo(1)
        assertThat(count("bid_notice_result_target_payloads", "source_payload_id", fixture.payloadId)).isEqualTo(1)
        assertThat(count("bid_notice_result_source_failures", "source_payload_id", fixture.payloadId)).isEqualTo(1)
        assertThat(count("bid_notice_result_participant_staging_rows", "source_payload_id", fixture.payloadId)).isEqualTo(1)
        assertThat(
            jdbc.queryForObject(
                "SELECT error_message FROM bid_notice_result_source_failures WHERE source_payload_id = ?",
                String::class.java,
                fixture.payloadId,
            ),
        ).hasSize(1000)
        val identity =
            jdbc.queryForMap(
                "SELECT bid_clsfc_no, rbid_no FROM bid_notice_result_source_failures WHERE source_payload_id = ?",
                fixture.payloadId,
            )
        assertThat(identity["bid_clsfc_no"]).isEqualTo("1")
        assertThat(identity["rbid_no"]).isEqualTo("001")
    }

    @Test
    fun `page가 direct target을 가져도 미귀속 failure의 target과 owner identity는 null로 저장한다`() {
        val fixture = fixture("UNATTRIBUTED")
        val command =
            evidence(fixture).copy(
                failures =
                    listOf(
                        BidNoticeResultFailureCommand(
                            1,
                            null,
                            null,
                            null,
                            null,
                            null,
                            "CROSS_NOTICE_ITEM",
                            null,
                            "cross notice",
                            json.readTree("""{"item":1}"""),
                        ),
                    ),
                participantRows = emptyList(),
            )

        port.save(command)

        assertThat(count("bid_notice_result_target_payloads", "source_payload_id", fixture.payloadId)).isEqualTo(1)
        val failure =
            jdbc.queryForMap(
                "SELECT collection_target_id, bid_notice_id, bid_result_id, bid_clsfc_no, rbid_no FROM bid_notice_result_source_failures WHERE source_payload_id = ?",
                fixture.payloadId,
            )
        assertThat(failure.values).containsOnlyNulls()
    }

    @Test
    fun `Job 최종 실패는 결과 원천 상태를 생성하고 재실행 시 같은 행을 갱신한다`() {
        val fixture = fixture("FAILURE")

        port.recordTerminalFailure(BidNoticeResultTerminalFailureCommand(fixture.jobId, "HTTP_500", "x".repeat(1100), NOW))
        port.recordTerminalFailure(BidNoticeResultTerminalFailureCommand(fixture.jobId, "TIMEOUT", "timeout", NOW.plusMinutes(1)))
        port.recordTerminalFailure(BidNoticeResultTerminalFailureCommand(Long.MAX_VALUE, "IGNORED", "ignored", NOW))

        assertThat(count("bid_notice_result_source_states", "bid_result_id", fixture.resultId)).isEqualTo(1)
        val state =
            jdbc.queryForMap(
                "SELECT observation_status, error_code, error_message, source_payload_id FROM bid_notice_result_source_states WHERE bid_result_id = ?",
                fixture.resultId,
            )
        assertThat(state["observation_status"]).isEqualTo("FETCH_FAILED")
        assertThat(state["error_code"]).isEqualTo("TIMEOUT")
        assertThat(state["error_message"]).isEqualTo("timeout")
        assertThat(state["source_payload_id"]).isNull()
    }

    private fun evidence(fixture: Fixture) =
        BidNoticeResultPageEvidenceCommand(
            fixture.payloadId,
            fixture.targetId,
            OPERATION,
            1,
            BidNoticeResultObservationCommand(NaraBidResultEnvelopeStatus.HAS_ROWS, 100, 2, 1, 1, 0),
            listOf(
                BidNoticeResultFailureCommand(
                    1,
                    fixture.targetId,
                    fixture.noticeId,
                    fixture.resultId,
                    "1",
                    "001",
                    "INVALID_ITEM",
                    "bidAmount",
                    "x".repeat(1100),
                    json.readTree("""{"item":1}"""),
                ),
            ),
            listOf(
                BidNoticeResultParticipantStageCommand(
                    fixture.targetId,
                    fixture.payloadId,
                    OPERATION,
                    1,
                    0,
                    NOW,
                    BidNoticeResultExecutionKey(fixture.noticeId, "1", "001"),
                    "1",
                    "1234567890",
                    "업체",
                    null,
                    BigDecimal("1000"),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                ),
            ),
            emptyList(),
            NOW,
        )

    private fun fixture(key: String): Fixture {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                "EVIDENCE-$key-${System.nanoTime()}",
                NOW,
                NOW,
            )
        jdbc.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        val noticeId =
            id(
                "INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status) VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL') RETURNING id",
                "E-${System.nanoTime()}",
                key,
            )
        val resultId =
            id(
                "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, '1', '001', 'OPENED') RETURNING id",
                noticeId,
            )
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id, business_type, direct_request_key, outcome)
                VALUES (?, 'DETAIL', ?, ?, ?, 'CONSTRUCTION', ?, 'PENDING') RETURNING id
                """.trimIndent(),
                runId,
                OPERATION.name,
                noticeId,
                resultId,
                "EVIDENCE-TARGET-$key-${System.nanoTime()}",
            )
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED') RETURNING id",
                "EVIDENCE-JOB-$key-${System.nanoTime()}",
                runId,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                     page_no, collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', ?, 'BID_NOTICE', 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb, ?, ?,
                        'BID_RESULT', 1, ?, 1, 2) RETURNING id
                """.trimIndent(),
                jobId,
                "EVIDENCE-PAYLOAD-$key-${System.nanoTime()}",
                OPERATION.name,
                NOW,
                runId,
                targetId,
            )
        return Fixture(noticeId, resultId, targetId, jobId, payloadId)
    }

    private fun count(
        table: String,
        column: String,
        id: Long,
    ): Int = requireNotNull(jdbc.queryForObject("SELECT COUNT(*) FROM $table WHERE $column = ?", Int::class.java, id))

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val noticeId: Long,
        val resultId: Long,
        val targetId: Long,
        val jobId: Long,
        val payloadId: Long,
    )

    private companion object {
        val NOW = OffsetDateTime.parse("2026-08-12T04:00:00Z")
        val OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
    }
}
