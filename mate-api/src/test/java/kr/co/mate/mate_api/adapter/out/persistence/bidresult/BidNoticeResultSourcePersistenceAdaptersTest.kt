package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultFinalizationContextPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadIngestionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultLogicalPageQuery
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultNoticeKey
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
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
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultSourcePersistenceAdaptersTest {
    @Autowired
    private lateinit var ingestion: BidNoticeResultSourcePayloadIngestionPort

    @Autowired
    private lateinit var sourcePort: BidNoticeResultSourcePayloadPort

    @Autowired
    private lateinit var contextPort: BidNoticeResultFinalizationContextPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val mapper = JsonMapper.builder().build()

    @Test
    fun `direct target의 기대 page와 원문 연결을 저장하고 완결 시 SOURCE_RECEIVED로 전이한다`() {
        val fixture = fixture("DIRECT")
        assertThat(ingestion.establishExpectedPageCount(fixture.targetId, 2, NOW)).isTrue()
        assertThat(ingestion.establishExpectedPageCount(fixture.targetId, 3, NOW)).isFalse()

        val first = ingestion.insert(command(fixture, page = 1, jobId = insertJob(fixture.runId, "D-1")))
        assertThat(ingestion.markSourceReceivedIfComplete(fixture.targetId, 2, NOW)).isFalse()
        val second = ingestion.insert(command(fixture, page = 2, jobId = insertJob(fixture.runId, "D-2")))

        assertThat(ingestion.markSourceReceivedIfComplete(fixture.targetId, 2, NOW)).isTrue()
        assertThat(sourcePort.findByProcessingJobId(first.processingJobId)).isEqualTo(first)
        assertThat(sourcePort.findForUpdate(second.id)).isEqualTo(second)
        assertThat(sourcePort.findByProcessingJobId(Long.MAX_VALUE)).isNull()
        assertThat(requireNotNull(contextPort.findTargetForUpdate(fixture.targetId)).outcome).isEqualTo("SOURCE_RECEIVED")
    }

    @Test
    fun `논리 page 조회는 삭제 행도 찾고 window 첫 page는 활성 행만 인정한다`() {
        val fixture = fixture("WINDOW")
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
        val query =
            BidNoticeResultLogicalPageQuery(fixture.runId, operation, BidType.CONSTRUCTION, BidNoticeResultRequestScope.WINDOW, 1, null)
        val saved =
            ingestion.insert(
                command(
                    fixture,
                    1,
                    insertJob(fixture.runId, "W-1"),
                    operation,
                    BidNoticeResultRequestScope.WINDOW,
                    targetId = null,
                    targetPages = null,
                ),
            )

        assertThat(ingestion.hasActiveWindowFirstPage(query)).isTrue()
        jdbcTemplate.update("UPDATE bid_notice_result_source_payloads SET deleted_at = ? WHERE id = ?", NOW, saved.id)
        assertThat(ingestion.hasActiveWindowFirstPage(query)).isFalse()
        assertThat(ingestion.findLogicalPageIncludingDeleted(query)?.id).isEqualTo(saved.id)
    }

    @Test
    fun `finalization context는 target 결과와 부모 공고를 잠가 읽고 NO_DATA를 전이한다`() {
        val fixture = fixture("CONTEXT")
        jdbcTemplate.update(
            "UPDATE bid_notice_result_collection_targets SET expected_payload_count = 1, outcome = 'SOURCE_RECEIVED', resolved_at = ? WHERE id = ?",
            NOW,
            fixture.targetId,
        )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_collection_target_results (target_id, bid_notice_id, bid_result_id) VALUES (?, ?, ?)",
            fixture.targetId,
            fixture.noticeId,
            fixture.resultId,
        )

        val target = requireNotNull(contextPort.findTarget(fixture.targetId))
        val parents = contextPort.findActiveNoticesForUpdate(setOf(BidNoticeResultNoticeKey("CONTEXT", "000")))

        assertThat(target.bidClassificationNo).isEqualTo("1")
        assertThat(contextPort.findTargetResultIdsForUpdate(fixture.targetId)).containsExactly(fixture.resultId)
        assertThat(parents.values.single().id).isEqualTo(fixture.noticeId)
        assertThat(contextPort.findActiveNoticesForUpdate(emptySet())).isEmpty()
        assertThat(contextPort.markTargetNoData(fixture.targetId, NOW.plusMinutes(1))).isTrue()
        assertThat(contextPort.markTargetNoData(fixture.targetId, NOW.plusMinutes(2))).isFalse()
    }

    @Test
    fun `활성 page 집합이 기대 count보다 많으면 C006이다`() {
        val fixture = fixture("OVER")
        assertThat(ingestion.establishExpectedPageCount(fixture.targetId, 1, NOW)).isTrue()
        ingestion.insert(command(fixture, 1, insertJob(fixture.runId, "O-1"), targetPages = 1))
        jdbcTemplate.update(
            "UPDATE bid_notice_result_source_payloads SET target_page_count = 2 WHERE collection_target_id = ?",
            fixture.targetId,
        )

        val exception = assertThrows<MateException> { ingestion.markSourceReceivedIfComplete(fixture.targetId, 1, NOW) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    private fun fixture(key: String): Fixture {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                key,
                NOW,
                NOW,
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        val noticeId =
            id(
                "INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status) VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL') RETURNING id",
                key,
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
                    (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                     business_type, direct_request_key, outcome)
                VALUES (?, 'DETAIL', ?, ?, ?, 'CONSTRUCTION', ?, 'PENDING') RETURNING id
                """.trimIndent(),
                runId,
                PARTICIPANT.name,
                noticeId,
                resultId,
                "SOURCE-TARGET-$runId",
            )
        return Fixture(runId, noticeId, resultId, targetId)
    }

    private fun insertJob(
        runId: Long,
        key: String,
    ): Long =
        id(
            "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'RECEIVED') RETURNING id",
            "$key-$runId",
            runId,
        )

    private fun command(
        fixture: Fixture,
        page: Int,
        jobId: Long,
        operation: BidNoticeResultSourceOperation = PARTICIPANT,
        scope: BidNoticeResultRequestScope = BidNoticeResultRequestScope.BID_NOTICE,
        targetId: Long? = fixture.targetId,
        targetPages: Int? = 2,
    ) = BidNoticeResultSourcePayloadInsertCommand(
        jobId,
        "payload-$jobId",
        operation,
        scope,
        BidType.CONSTRUCTION,
        mapper.readTree("""{"pageNo":$page}"""),
        mapper.readTree("""{"response":{}}"""),
        NOW,
        fixture.runId,
        page,
        targetId,
        targetPages,
        0,
        NOW,
    )

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val runId: Long,
        val noticeId: Long,
        val resultId: Long,
        val targetId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val PARTICIPANT = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
    }
}
