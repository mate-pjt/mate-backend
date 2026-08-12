package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultProjectionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarNoRowsCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.model.BidNoticeResultExecutionKey
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionApplyResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultProjectionPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BidNoticeResultProjectionPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `scalar 원문은 최신성 및 fingerprint 계약에 따라 반영 멱등 무시 충돌을 구분한다`() {
        val fixture = fixture("LATEST")
        val first = opening(fixture, VERSION, FP_A, "최초")

        assertThat(port.apply(first)).isEqualTo(BidNoticeResultProjectionApplyResult.APPLIED)
        val storedVersion =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT source_version_at FROM bid_notice_result_source_states WHERE bid_result_id = ? AND source_operation = ?",
                    OffsetDateTime::class.java,
                    fixture.resultId,
                    OPENING.name,
                ),
            )
        assertThat(storedVersion).isEqualTo(VERSION)
        assertThat(port.apply(first)).isEqualTo(BidNoticeResultProjectionApplyResult.DUPLICATE)
        assertThat(port.apply(opening(fixture, VERSION.minusSeconds(1), FP_B, "과거")))
            .isEqualTo(BidNoticeResultProjectionApplyResult.SUPERSEDED)
        assertThat(port.apply(opening(fixture, VERSION.plusSeconds(1), FP_B, "최신")))
            .isEqualTo(BidNoticeResultProjectionApplyResult.APPLIED)
        assertThrows<NaraSourcePayloadJobPermanentException> {
            port.apply(opening(fixture, VERSION.plusSeconds(1), FP_A, "충돌"))
        }

        assertThat(status(fixture.resultId)).isEqualTo("OPENED")
        assertThat(message(fixture.resultId)).isEqualTo("최신")
    }

    @Test
    fun `서로 다른 공식 종료 상태는 영구 충돌하고 기존 상태를 보존한다`() {
        val fixture = fixture("TERMINAL")
        jdbc.update("UPDATE bid_notice_results SET result_status = 'AWARDED' WHERE id = ?", fixture.resultId)

        assertThrows<NaraSourcePayloadJobPermanentException> {
            port.apply(
                BidNoticeResultScalarProjectionCommand.Failing(
                    fixture.payloadId,
                    null,
                    FAILING,
                    VERSION,
                    NOW,
                    FP_A,
                    fixture.key,
                    "유찰",
                ),
            )
        }

        assertThat(status(fixture.resultId)).isEqualTo("AWARDED")
    }

    @Test
    fun `낙찰 0건은 개찰 완료 결과만 낙찰 대기로 전이하고 빈 결과 목록은 정상 처리한다`() {
        val fixture = fixture("NO-ROWS", FINAL_AWARD)
        val awardedId = result(fixture.noticeId, "2", "AWARDED")
        val command =
            BidNoticeResultScalarNoRowsCommand(
                fixture.payloadId,
                fixture.targetId,
                FINAL_AWARD,
                VERSION,
                NOW,
                FP_A,
                listOf(fixture.resultId, awardedId, fixture.resultId),
            )

        assertThat(port.applyNoRows(command)).isEqualTo(BidNoticeResultProjectionApplyResult.APPLIED)
        assertThat(status(fixture.resultId)).isEqualTo("AWARD_PENDING")
        assertThat(status(awardedId)).isEqualTo("AWARDED")
        assertThat(port.applyNoRows(command.copy(bidResultIds = emptyList())))
            .isEqualTo(BidNoticeResultProjectionApplyResult.APPLIED)
    }

    @Test
    fun `낙찰 유찰 재입찰 명령은 각 업무 필드와 상태 전이를 저장한다`() {
        val awardFixture = fixture("AWARD", FINAL_AWARD)
        val award =
            BidNoticeResultScalarProjectionCommand.FinalAward(
                awardFixture.payloadId,
                awardFixture.targetId,
                FINAL_AWARD,
                VERSION,
                NOW,
                FP_A,
                awardFixture.key,
                7,
                "낙찰사",
                "1234567890",
                "대표",
                "주소",
                "전화",
                BigDecimal("1234.50"),
                BigDecimal("87.745"),
                NOW.minusHours(1),
                LocalDate.parse("2026-08-12"),
                "담당자",
            )
        assertThat(port.apply(award)).isEqualTo(BidNoticeResultProjectionApplyResult.APPLIED)
        assertThat(status(awardFixture.resultId)).isEqualTo("AWARDED")
        assertThat(
            jdbc.queryForObject("SELECT winner_name FROM bid_notice_results WHERE id = ?", String::class.java, awardFixture.resultId),
        ).isEqualTo("낙찰사")

        val failingFixture = fixture("FAILING", FAILING)
        assertThat(
            port.apply(
                BidNoticeResultScalarProjectionCommand.Failing(
                    failingFixture.payloadId,
                    failingFixture.targetId,
                    FAILING,
                    VERSION,
                    NOW,
                    FP_A,
                    failingFixture.key,
                    "유찰 사유",
                ),
            ),
        ).isEqualTo(BidNoticeResultProjectionApplyResult.APPLIED)
        assertThat(status(failingFixture.resultId)).isEqualTo("UNSUCCESSFUL")

        val rebidFixture = fixture("REBID", REBID)
        jdbc.update("UPDATE bid_notice_results SET result_status = 'UNSUCCESSFUL' WHERE id = ?", rebidFixture.resultId)
        val nextKey = BidNoticeResultExecutionKey(rebidFixture.noticeId, "1", "002")
        assertThat(
            port.apply(
                BidNoticeResultScalarProjectionCommand.Rebid(
                    rebidFixture.payloadId,
                    rebidFixture.targetId,
                    REBID,
                    VERSION,
                    NOW,
                    FP_A,
                    nextKey,
                    rebidFixture.resultId,
                    NOW.plusDays(1),
                    NOW.plusDays(2),
                    "재입찰",
                ),
            ),
        ).isEqualTo(BidNoticeResultProjectionApplyResult.APPLIED)
        assertThat(status(rebidFixture.resultId)).isEqualTo("REBID")
        assertThat(
            jdbc.queryForObject(
                "SELECT result_status FROM bid_notice_results WHERE bid_notice_id = ? AND rbid_no = '002'",
                String::class.java,
                rebidFixture.noticeId,
            ),
        ).isEqualTo("NOT_PUBLISHED")
    }

    private fun opening(
        fixture: Fixture,
        version: OffsetDateTime,
        fingerprint: String,
        notice: String,
    ) = BidNoticeResultScalarProjectionCommand.OpeningSummary(
        0,
        fixture.payloadId,
        null,
        OPENING,
        version,
        NOW,
        fingerprint,
        fixture.key,
        NOW.minusHours(1),
        3,
        NaraBidResultOpeningProgress.OPENED,
        notice,
    )

    private fun fixture(
        key: String,
        operation: BidNoticeResultSourceOperation = OPENING,
    ): Fixture {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                "PROJECTION-$key-${System.nanoTime()}",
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
                "P-${System.nanoTime()}",
                key,
            )
        val resultId = result(noticeId, "1", "OPENED")
        val targetId =
            if (operation.targetStage.name == "SUMMARY") {
                0L
            } else {
                id(
                    """
                    INSERT INTO bid_notice_result_collection_targets
                        (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                         business_type, direct_request_key, outcome)
                    VALUES (?, ?, ?, ?, ?, 'CONSTRUCTION', ?, 'PENDING')
                    RETURNING id
                    """.trimIndent(),
                    runId,
                    operation.targetStage.name,
                    operation.name,
                    noticeId,
                    if (operation.targetBinding.name == "RESULT") resultId else null,
                    "TARGET-$key-${System.nanoTime()}",
                )
            }
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED') RETURNING id",
                "JOB-$key-${System.nanoTime()}",
                runId,
            )
        val payloadId =
            id(
                """
                INSERT INTO bid_notice_result_source_payloads
                    (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                     request_params, payload_json, fetched_at, collection_run_id, collection_operation, page_no,
                     collection_target_id, target_page_count, item_count)
                VALUES (?, ?, 'NARA', ?, ?, 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb, ?, ?, 'BID_RESULT', 1, ?, ?, 1)
                RETURNING id
                """.trimIndent(),
                jobId,
                "PAYLOAD-$key-${System.nanoTime()}",
                operation.name,
                if (operation.targetStage.name == "SUMMARY") "WINDOW" else "BID_NOTICE",
                NOW,
                runId,
                targetId.takeIf { it != 0L },
                1.takeIf { targetId != 0L },
            )
        return Fixture(noticeId, resultId, targetId, payloadId, BidNoticeResultExecutionKey(noticeId, "1", "001"))
    }

    private fun result(
        noticeId: Long,
        classification: String,
        status: String,
    ): Long =
        id(
            "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) VALUES (?, ?, '001', ?) RETURNING id",
            noticeId,
            classification,
            status,
        )

    private fun status(resultId: Long): String =
        requireNotNull(jdbc.queryForObject("SELECT result_status FROM bid_notice_results WHERE id = ?", String::class.java, resultId))

    private fun message(resultId: Long): String? =
        jdbc.queryForObject("SELECT opening_result_message FROM bid_notice_results WHERE id = ?", String::class.java, resultId)

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val noticeId: Long,
        val resultId: Long,
        val targetId: Long,
        val payloadId: Long,
        val key: BidNoticeResultExecutionKey,
    )

    private companion object {
        val NOW = OffsetDateTime.parse("2026-08-12T03:00:00Z")
        val VERSION = OffsetDateTime.parse("2026-08-12T02:00:00Z")
        val OPENING = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
        val FINAL_AWARD = BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK
        val FAILING = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_FAILING
        val REBID = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID
        val FP_A = "a".repeat(64)
        val FP_B = "b".repeat(64)
    }
}
