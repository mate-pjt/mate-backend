package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultWholeSetFinalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultWholeSetFinalizeResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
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
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultReserveWholeSetWriterTest {
    @Autowired
    private lateinit var writer: BidNoticeResultReserveWholeSetWriter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `완결된 예비가격 목록은 순번대로 전체 반영하고 같은 증거 재처리는 멱등이다`() {
        val fixture = fixture("COMPLETE")
        staging(fixture, 2, "1100", selected = true, commonPrice = "1500")
        staging(fixture, 1, "1000", selected = false, commonPrice = "1500")

        assertThat(writer.finalize(command(fixture.targetId))).isEqualTo(BidNoticeResultWholeSetFinalizeResult.APPLIED)
        assertThat(writer.finalize(command(fixture.targetId))).isEqualTo(BidNoticeResultWholeSetFinalizeResult.DUPLICATE)
        assertThat(
            jdbc
                .queryForList(
                    "SELECT candidate_price FROM bid_notice_result_reserve_prices WHERE bid_result_id = ? AND deleted_at IS NULL ORDER BY sequence_no",
                    java.math.BigDecimal::class.java,
                    fixture.resultId,
                ).map { it.stripTrailingZeros().toPlainString() },
        ).containsExactly("1000", "1100")
        assertThat(
            jdbc.queryForObject(
                "SELECT planned_price FROM bid_notice_results WHERE id = ?",
                java.math.BigDecimal::class.java,
                fixture.resultId,
            ),
        ).isEqualByComparingTo("1500".toBigDecimal())
    }

    @Test
    fun `예비가격 순번 누락과 공통값 불일치는 영구 실패하고 결과를 쓰지 않는다`() {
        val missing = fixture("MISSING")
        staging(missing, 1, "1000", selected = false, declared = 2)
        assertThrows<NaraSourcePayloadJobPermanentException> { writer.finalize(command(missing.targetId)) }
        assertThat(activePrices(missing.resultId)).isZero()

        val conflicting = fixture("CONFLICT")
        staging(conflicting, 1, "1000", selected = false, commonPrice = "1500")
        staging(conflicting, 2, "1100", selected = true, commonPrice = "1600")
        assertThrows<NaraSourcePayloadJobPermanentException> { writer.finalize(command(conflicting.targetId)) }
        assertThat(activePrices(conflicting.resultId)).isZero()
    }

    @Test
    fun `후보가 없는 정상 행은 기존 후보를 비우고 공통 메타데이터만 반영한다`() {
        val fixture = fixture("METADATA-ONLY")
        jdbc.update(
            """
            INSERT INTO bid_notice_result_reserve_prices
                (bid_result_id, sequence_no, candidate_price, selected, last_source_payload_id,
                 last_target_id, source_operation)
            VALUES (?, 1, 1000, false, ?, ?, ?)
            """.trimIndent(),
            fixture.resultId,
            fixture.payloadId,
            fixture.targetId,
            OPERATION.name,
        )
        metadataOnlyStaging(fixture)

        assertThat(writer.finalize(command(fixture.targetId))).isEqualTo(BidNoticeResultWholeSetFinalizeResult.APPLIED)
        assertThat(activePrices(fixture.resultId)).isZero()
        assertThat(
            jdbc.queryForObject(
                "SELECT planned_price FROM bid_notice_results WHERE id = ?",
                java.math.BigDecimal::class.java,
                fixture.resultId,
            ),
        ).isEqualByComparingTo("44216598".toBigDecimal())
        assertThat(
            jdbc.queryForObject(
                "SELECT declared_reserve_price_count FROM bid_notice_results WHERE id = ?",
                Int::class.java,
                fixture.resultId,
            ),
        ).isEqualTo(1)
    }

    @Test
    fun `후보 행과 metadata-only 행이 섞이면 영구 실패한다`() {
        val fixture = fixture("MIXED")
        staging(fixture, 1, "1000", selected = false, declared = 1)
        metadataOnlyStaging(fixture, sourceItemIndex = 1)

        assertThrows<NaraSourcePayloadJobPermanentException> { writer.finalize(command(fixture.targetId)) }
        assertThat(activePrices(fixture.resultId)).isZero()
    }

    private fun fixture(key: String): Fixture {
        val runId =
            id(
                "INSERT INTO nara_collection_runs (collection_run_key, collection_mode, window_start, window_end, status) VALUES (?, 'BACKFILL', ?, ?, 'RUNNING') RETURNING id",
                "RESERVE-$key-${System.nanoTime()}",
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
                "R-${System.nanoTime()}",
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
                    (collection_run_id, target_stage, source_operation, bid_notice_id, business_type, direct_request_key, outcome)
                VALUES (?, 'DETAIL', ?, ?, 'CONSTRUCTION', ?, 'PENDING') RETURNING id
                """.trimIndent(),
                runId,
                OPERATION.name,
                noticeId,
                "RESERVE-TARGET-$key-${System.nanoTime()}",
            )
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED') RETURNING id",
                "RESERVE-JOB-$key-${System.nanoTime()}",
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
                "RESERVE-PAYLOAD-$key-${System.nanoTime()}",
                OPERATION.name,
                NOW,
                runId,
                targetId,
            )
        return Fixture(noticeId, resultId, targetId, payloadId)
    }

    private fun staging(
        fixture: Fixture,
        sequence: Int,
        price: String,
        selected: Boolean,
        declared: Int = 2,
        commonPrice: String = "1500",
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_result_reserve_price_staging_rows
                (target_id, source_payload_id, source_operation, source_page_no, source_item_index,
                 bid_notice_id, bid_clsfc_no, rbid_no, source_version_at, sequence_no, candidate_price,
                 selected, declared_reserve_price_count, planned_price, base_amount, winner_selection_basis)
            VALUES (?, ?, ?, 1, ?, ?, '1', '001', ?, ?, ?, ?, ?, ?, 900, 'LOWEST')
            """.trimIndent(),
            fixture.targetId,
            fixture.payloadId,
            OPERATION.name,
            sequence - 1,
            fixture.noticeId,
            VERSION,
            sequence,
            price.toBigDecimal(),
            selected,
            declared,
            commonPrice.toBigDecimal(),
        )
    }

    private fun metadataOnlyStaging(
        fixture: Fixture,
        sourceItemIndex: Int = 0,
    ) {
        jdbc.update(
            """
            INSERT INTO bid_notice_result_reserve_price_staging_rows
                (target_id, source_payload_id, source_operation, source_page_no, source_item_index,
                 bid_notice_id, bid_clsfc_no, rbid_no, source_version_at, sequence_no, candidate_price,
                 selected, declared_reserve_price_count, planned_price, winner_selection_basis)
            VALUES (?, ?, ?, 1, ?, ?, '1', '001', ?, NULL, NULL, false, 1, 44216598, 'LOWEST')
            """.trimIndent(),
            fixture.targetId,
            fixture.payloadId,
            OPERATION.name,
            sourceItemIndex,
            fixture.noticeId,
            VERSION,
        )
    }

    private fun command(targetId: Long) = BidNoticeResultWholeSetFinalizeCommand(targetId, OPERATION, NOW.plusHours(1))

    private fun activePrices(resultId: Long): Int =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM bid_notice_result_reserve_prices WHERE bid_result_id = ? AND deleted_at IS NULL",
                Int::class.java,
                resultId,
            ),
        )

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbc.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val noticeId: Long,
        val resultId: Long,
        val targetId: Long,
        val payloadId: Long,
    )

    private companion object {
        val NOW = OffsetDateTime.parse("2026-08-12T05:00:00Z")
        val VERSION = OffsetDateTime.parse("2026-08-12T04:00:00Z")
        val OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL
    }
}
