package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultParticipantPageCondition
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultPublicQueryPort
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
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
class BidNoticeResultPublicQueryPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeResultPublicQueryPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `결과가 없으면 공고 개찰시각과 notice recheck를 반환한다`() {
        val noticeId = insertNotice("EMPTY")
        insertRecheck(noticeId, null, "OPENING_RESULT", "ACTIVE")

        val section = requireNotNull(port.findSection(noticeId))

        assertThat(section.results).isEmpty()
        assertThat(section.noticePlannedOpenAt).isEqualTo(NOW)
        assertThat(section.noticeRecheck?.nextCheckAt).isEqualTo(NOW.plusMinutes(10))
        assertThat(port.findSection(Long.MAX_VALUE)).isNull()
    }

    @Test
    fun `분류별 최신 재입찰 결과와 직전 재입찰 및 낙찰자를 조립한다`() {
        val noticeId = insertNotice("LATEST")
        val previous = insertResult(noticeId, "1", "001", "REBID", rebid = true)
        val latest = insertResult(noticeId, "1", "002", "AWARDED", winner = true)
        insertResult(noticeId, "2", "001", "UNSUCCESSFUL", failingReason = "무응찰")
        insertRecheck(noticeId, latest, "FINAL_AWARD", "COMPLETED")

        val section = requireNotNull(port.findSection(noticeId))

        assertThat(section.noticeRecheck).isNull()
        assertThat(section.results.map { it.bidClassificationNo }).containsExactly("1", "2")
        val awarded = section.results.first()
        assertThat(awarded.bidResultId).isEqualTo(latest)
        assertThat(awarded.resultStatus).isEqualTo(BidNoticeResultStatus.AWARDED)
        assertThat(awarded.winner?.companyName).isEqualTo("낙찰업체")
        assertThat(awarded.rebid?.previousBidResultId).isEqualTo(previous)
        assertThat(awarded.recheck?.status?.name).isEqualTo("COMPLETED")
        assertThat(section.results.last().failingReason).isEqualTo("무응찰")
    }

    @Test
    fun `현재 재입찰 상세가 아직 없으면 과거 재입찰로 대체하지 않는다`() {
        val noticeId = insertNotice("REBID-PENDING")
        insertResult(noticeId, "1", "001", "REBID", rebid = true)
        val current = insertResult(noticeId, "1", "002", "REBID")

        val result = requireNotNull(port.findSection(noticeId)).results.single()

        assertThat(result.bidResultId).isEqualTo(current)
        assertThat(result.resultStatus).isEqualTo(BidNoticeResultStatus.REBID)
        assertThat(result.rebid).isNull()
    }

    @Test
    fun `현재 재입찰 상세가 완성되면 현재 실행의 전이 정보를 반환한다`() {
        val noticeId = insertNotice("REBID-COMPLETE")
        val current = insertResult(noticeId, "1", "001", "REBID", rebid = true)

        val result = requireNotNull(port.findSection(noticeId)).results.single()

        assertThat(result.rebid?.previousBidResultId).isEqualTo(current)
        assertThat(result.rebid?.bidDeadlineAt).isEqualTo(NOW.plusDays(1))
        assertThat(result.rebid?.openAt).isEqualTo(NOW.plusDays(1).plusHours(1))
    }

    @Test
    fun `직전 재입찰 상세가 아직 없으면 최신 결과에서 재입찰 문맥을 생략한다`() {
        val noticeId = insertNotice("PREV-REBID-PENDING")
        insertResult(noticeId, "1", "001", "REBID")
        val current = insertResult(noticeId, "1", "002", "OPENED")

        val result = requireNotNull(port.findSection(noticeId)).results.single()

        assertThat(result.bidResultId).isEqualTo(current)
        assertThat(result.resultStatus).isEqualTo(BidNoticeResultStatus.OPENED)
        assertThat(result.rebid).isNull()
    }

    @Test
    fun `참여업체는 숫자 순위 우선과 source order로 page 조회한다`() {
        val noticeId = insertNotice("PARTICIPANT")
        val resultId = insertResult(noticeId, "1", "001", "OPENED")
        val evidence = insertParticipantEvidence(noticeId, resultId)
        insertParticipant(resultId, evidence, "10", 1, "열 번째")
        insertParticipant(resultId, evidence, "2", 2, "두 번째")
        insertParticipant(resultId, evidence, "공동", 3, "순위 없음")

        val firstPage = requireNotNull(port.findParticipants(BidNoticeResultParticipantPageCondition(noticeId, resultId, 0, 2)))
        val secondPage = requireNotNull(port.findParticipants(BidNoticeResultParticipantPageCondition(noticeId, resultId, 2, 2)))

        assertThat(firstPage.totalElements).isEqualTo(3)
        assertThat(firstPage.participants.map { it.companyName }).containsExactly("두 번째", "열 번째")
        assertThat(secondPage.participants.map { it.companyName }).containsExactly("순위 없음")
        assertThat(port.findParticipants(BidNoticeResultParticipantPageCondition(noticeId, resultId + 999, 0, 10))).isNull()
    }

    @Test
    fun `낙찰자 식별값이 부분 저장되거나 상태와 맞지 않으면 C006이다`() {
        val partialNotice = insertNotice("PARTIAL")
        insertResult(partialNotice, "1", "001", "AWARDED", winnerNameOnly = true)
        val wrongStatusNotice = insertNotice("WRONG")
        insertResult(wrongStatusNotice, "1", "001", "OPENED", winner = true)

        listOf(partialNotice, wrongStatusNotice).forEach { noticeId ->
            val exception = assertThrows<MateException> { port.findSection(noticeId) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    private fun insertNotice(key: String): Long =
        id(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status, open_date)
            VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL', ?)
            RETURNING id
            """.trimIndent(),
            key,
            key,
            NOW,
        )

    private fun insertResult(
        noticeId: Long,
        classification: String,
        rebidNo: String,
        status: String,
        winner: Boolean = false,
        winnerNameOnly: Boolean = false,
        rebid: Boolean = false,
        failingReason: String? = null,
    ): Long =
        id(
            """
            INSERT INTO bid_notice_results
                (bid_notice_id, bid_clsfc_no, rbid_no, result_status, planned_open_at, actual_open_at,
                 winner_name, winner_business_no, successful_bid_amount, failing_reason,
                 rebid_reason, rebid_deadline_at, rebid_open_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            noticeId,
            classification,
            rebidNo,
            status,
            NOW,
            NOW.plusMinutes(1),
            if (winner || winnerNameOnly) "낙찰업체" else null,
            if (winner) "1234567890" else null,
            if (winner) 1000 else null,
            failingReason,
            if (rebid) "재입찰" else null,
            if (rebid) NOW.plusDays(1) else null,
            if (rebid) NOW.plusDays(1).plusHours(1) else null,
        )

    private fun insertRecheck(
        noticeId: Long,
        resultId: Long?,
        phase: String,
        status: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_recheck_states
                (bid_notice_id, bid_result_id, phase, recheck_status, base_open_at,
                 next_check_at, completed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            noticeId,
            resultId,
            phase,
            status,
            NOW,
            if (status == "ACTIVE") NOW.plusMinutes(10) else null,
            if (status == "COMPLETED") NOW.plusMinutes(20) else null,
        )
    }

    private fun insertParticipantEvidence(
        noticeId: Long,
        resultId: Long,
    ): Evidence {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                "PUBLIC-$noticeId",
                NOW,
                NOW,
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                     business_type, direct_request_key, expected_payload_count, outcome, resolved_at)
                VALUES (?, 'DETAIL', ?, ?, ?, 'CONSTRUCTION', ?, 1, 'SOURCE_RECEIVED', ?) RETURNING id
                """.trimIndent(),
                runId,
                PARTICIPANT_OPERATION,
                noticeId,
                resultId,
                "PUBLIC-TARGET-$noticeId",
                NOW,
            )
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED') RETURNING id",
                "PUBLIC-JOB-$noticeId",
                runId,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                     page_no, collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', ?, 'BID_NOTICE', 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb,
                        ?, ?, 'BID_RESULT', 1, ?, 1, 3) RETURNING id
                """.trimIndent(),
                jobId,
                "PUBLIC-PAYLOAD-$noticeId",
                PARTICIPANT_OPERATION,
                NOW,
                runId,
                targetId,
            )
        return Evidence(targetId, payloadId)
    }

    private fun insertParticipant(
        resultId: Long,
        evidence: Evidence,
        rank: String,
        order: Int,
        name: String,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO bid_notice_result_participants
                (bid_result_id, opening_rank, participant_name, source_row_order,
                 last_source_payload_id, last_target_id, source_operation)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            resultId,
            rank,
            name,
            order,
            evidence.payloadId,
            evidence.targetId,
            PARTICIPANT_OPERATION,
        )
    }

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private data class Evidence(
        val targetId: Long,
        val payloadId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        const val PARTICIPANT_OPERATION = "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT"
    }
}
