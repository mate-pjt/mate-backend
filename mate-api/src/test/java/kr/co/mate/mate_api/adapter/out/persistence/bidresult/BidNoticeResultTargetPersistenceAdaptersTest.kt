package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultDetailTargetSnapshotUseCase
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetInsertItem
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultDetailTargetSnapshotPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultTargetFailurePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultUnresolvedTargetQueryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultFailureInsertCommand
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultDetailRequestKey
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.impl.DSL
import org.jooq.impl.DefaultExecuteListener
import org.jooq.impl.DefaultExecuteListenerProvider
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultTargetPersistenceAdaptersTest {
    @Autowired
    private lateinit var snapshotPort: BidNoticeResultDetailTargetSnapshotPort

    @Autowired
    private lateinit var unresolvedPort: BidNoticeResultUnresolvedTargetQueryPort

    @Autowired
    private lateinit var failurePort: BidNoticeResultTargetFailurePort

    @Autowired
    private lateinit var snapshotUseCase: BidNoticeResultDetailTargetSnapshotUseCase

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var windowSummaryPageInvariantReader: BidNoticeResultWindowSummaryPageInvariantReader

    @Test
    fun `detail snapshot context는 없는 Run과 시작된 빈 Run을 구분하고 marker를 복원한다`() {
        assertThat(snapshotPort.lockContext(Long.MAX_VALUE)).isNull()
        val fixture = fixture("CONTEXT")

        val before = requireNotNull(snapshotPort.lockContext(fixture.runId))
        assertThat(before.existingMarker).isNull()
        assertThat(before.summaryJobStatuses).isEmpty()
        assertThat(before.summaryTargets).isEmpty()
        assertThat(before.discoveries).isEmpty()

        val marker = snapshotPort.insertSnapshot(fixture.runId, emptyList(), NOW)
        val after = requireNotNull(snapshotPort.lockContext(fixture.runId))
        assertThat(after.existingMarker).isEqualTo(marker)
        assertThat(after.existingMarker?.selectedTargetCount).isZero()
    }

    @Test
    fun `detail snapshot의 result 및 notice binding target을 저장하고 keyset 조회한다`() {
        val fixture = fixture("TARGETS")
        val items =
            listOf(
                item(fixture, PARTICIPANT, fixture.resultId, emptyList()),
                item(fixture, FINAL_AWARD, null, listOf(fixture.resultId)),
            )

        val marker = snapshotPort.insertSnapshot(fixture.runId, items, NOW)
        val first = unresolvedPort.find(fixture.runId, null, 1)
        val second = unresolvedPort.find(fixture.runId, first.targets.single().targetId, 10)

        assertThat(marker.selectedTargetCount).isEqualTo(2)
        assertThat(snapshotPort.validateStoredSnapshot(fixture.runId)).isEqualTo(marker)
        assertThat(first.markerCount).isEqualTo(2)
        assertThat(first.detailTargetCount).isEqualTo(2)
        assertThat(first.targets.single().bidResultId).isEqualTo(fixture.resultId)
        assertThat(second.targets.single().bidResultId).isNull()
    }

    @Test
    fun `한 번에 저장하는 행 수를 넘어도 대상과 결과 연결을 빠짐없이 짝지어 저장한다`() {
        val many = fixture("MANY")
        val few = fixture("FEW").copy(runId = many.runId)
        val manyResultIds = listOf(many.resultId) + insertResults(many.noticeId, 1_000)
        val fewResultIds = listOf(few.resultId) + insertResults(few.noticeId, 1)
        val items =
            manyResultIds.map { item(many, PARTICIPANT, it, emptyList()) } +
                item(many, FINAL_AWARD, null, manyResultIds) +
                item(few, FINAL_AWARD, null, fewResultIds)

        val marker = snapshotPort.insertSnapshot(many.runId, items, NOW)

        assertThat(marker.selectedTargetCount).isEqualTo(1_003)
        assertThat(linkedResultIds(many)).containsExactlyInAnyOrderElementsOf(manyResultIds)
        assertThat(linkedResultIds(few)).containsExactlyInAnyOrderElementsOf(fewResultIds)
    }

    @Test
    fun `대상과 결과 연결이 늘어도 DB를 오가는 횟수는 같다`() {
        val counts =
            listOf(1, 5).map { size ->
                val fixture = fixture("ROUND-TRIP-$size")
                val resultIds = listOf(fixture.resultId) + insertResults(fixture.noticeId, size - 1)
                val items = resultIds.map { item(fixture, PARTICIPANT, it, emptyList()) } + item(fixture, FINAL_AWARD, null, resultIds)
                countExecutions { it.insertSnapshot(fixture.runId, items, NOW) }
            }

        assertThat(counts.last()).isEqualTo(counts.first())
    }

    @Test
    fun `외부 실패 저장은 target을 terminal 전이하고 unresolved 조회에서 제거한다`() {
        val fixture = fixture("FAILURE")
        snapshotPort.insertSnapshot(fixture.runId, listOf(item(fixture, PARTICIPANT, fixture.resultId, emptyList())), NOW)
        val targetId =
            unresolvedPort
                .find(fixture.runId, null, 10)
                .targets
                .single()
                .targetId
        val locked = requireNotNull(failurePort.lockTarget(targetId))

        val saved =
            failurePort.insertFailure(
                BidNoticeResultFailureInsertCommand(
                    targetId,
                    locked.directRequestKey,
                    1,
                    "TIMEOUT",
                    "HTTP_504",
                    "timeout",
                    true,
                    NOW,
                ),
            )

        assertThat(failurePort.findFailure(targetId)).isEqualTo(saved)
        assertThat(requireNotNull(failurePort.lockTarget(targetId)).outcome).isEqualTo("EXTERNAL_FAILED")
        assertThat(unresolvedPort.find(fixture.runId, null, 10).targets).isEmpty()
        assertThat(failurePort.lockTarget(Long.MAX_VALUE)).isNull()
    }

    @Test
    fun `중복 request key와 operation binding 모순은 C006이다`() {
        val fixture = fixture("INVALID")
        val valid = item(fixture, PARTICIPANT, fixture.resultId, emptyList())
        val duplicate = listOf(valid, valid.copy())
        val invalidBinding = valid.copy(bidResultId = null)

        listOf(duplicate, listOf(invalidBinding)).forEach { items ->
            val exception = assertThrows<MateException> { snapshotPort.insertSnapshot(fixture.runId, items, NOW) }
            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }

    @Test
    fun `Backfill Window 후속 page가 누락되면 detail snapshot을 저장하지 않는다`() {
        val fixture = fixture("INCOMPLETE-WINDOW")
        val jobId =
            id(
                "INSERT INTO nara_source_payload_processing_jobs (payload_type, request_key, collection_run_id, collection_operation, page_no, status, item_count, succeeded_item_count) VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'PROCESSED', 100, 100) RETURNING id",
                "WINDOW-JOB-${fixture.runId}",
                fixture.runId,
            )
        val payloadId =
            id(
                "INSERT INTO bid_notice_result_source_payloads (processing_job_id, request_key, source, source_operation, request_scope, business_type, request_params, payload_json, fetched_at, collection_run_id, collection_operation, page_no, item_count) VALUES (?, ?, 'NARA', 'GET_OPENG_RESULT_LIST_INFO_CNSTWK', 'WINDOW', 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb, ?, ?, 'BID_RESULT', 1, 100) RETURNING id",
                jobId,
                "WINDOW-PAYLOAD-${fixture.runId}",
                NOW,
                fixture.runId,
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_source_payload_observations (source_payload_id, envelope_status, reported_num_of_rows, reported_total_count, succeeded_item_count, failed_item_count, excluded_item_count, normalized_at) VALUES (?, 'HAS_ROWS', 100, 150, 100, 0, 0, ?)",
            payloadId,
            NOW,
        )

        val exception = assertThrows<MateException> { snapshotUseCase.create(fixture.runId) }

        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(snapshotPort.lockContext(fixture.runId)?.existingMarker).isNull()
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
        return Fixture(runId, noticeId, resultId)
    }

    private fun insertResults(
        noticeId: Long,
        count: Int,
    ): List<Long> =
        jdbcTemplate.queryForList(
            "INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status) SELECT ?, (n + 1)::text, '001', 'OPENED' FROM generate_series(1, ?) n RETURNING id",
            Long::class.java,
            noticeId,
            count,
        )

    private fun linkedResultIds(fixture: Fixture): List<Long> =
        jdbcTemplate.queryForList(
            "SELECT r.bid_result_id FROM bid_notice_result_collection_target_results r JOIN bid_notice_result_collection_targets t ON t.id = r.target_id WHERE t.collection_run_id = ? AND t.bid_notice_id = ?",
            Long::class.java,
            fixture.runId,
            fixture.noticeId,
        )

    private fun countExecutions(action: (BidNoticeResultDetailTargetSnapshotPersistenceAdapter) -> Unit): Int {
        val count = AtomicInteger()
        val listener =
            object : DefaultExecuteListener() {
                override fun executeStart(ctx: ExecuteContext) {
                    count.incrementAndGet()
                }
            }
        val configuration = dsl.configuration().derive(DefaultExecuteListenerProvider(listener))
        action(BidNoticeResultDetailTargetSnapshotPersistenceAdapter(DSL.using(configuration), windowSummaryPageInvariantReader))
        return count.get()
    }

    private fun item(
        fixture: Fixture,
        operation: BidNoticeResultSourceOperation,
        resultId: Long?,
        targetResultIds: List<Long>,
    ) = BidNoticeResultDetailTargetInsertItem(
        operation,
        BidType.CONSTRUCTION,
        fixture.noticeId,
        resultId,
        targetResultIds,
        BidNoticeResultDetailRequestKey.create(fixture.runId, operation, fixture.noticeId, resultId),
    )

    private fun id(
        sql: String,
        vararg args: Any?,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private data class Fixture(
        val runId: Long,
        val noticeId: Long,
        val resultId: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val PARTICIPANT = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
        val FINAL_AWARD = BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK
    }
}
