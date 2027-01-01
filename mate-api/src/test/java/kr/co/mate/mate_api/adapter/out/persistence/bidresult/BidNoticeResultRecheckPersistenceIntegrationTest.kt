package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultRecheckLifecyclePort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckSnapshotInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultRecheckTargetInsertItem
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckPhase
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRecheckStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.jooq.ExecuteListener
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class BidNoticeResultRecheckPersistenceIntegrationTest {
    @Autowired
    private lateinit var lifecycle: BidNoticeResultRecheckLifecyclePort

    @Autowired
    private lateinit var adapter: BidNoticeResultRecheckRunPersistenceAdapter

    @Autowired
    private lateinit var dueSelector: BidNoticeResultRecheckDueSelector

    @Autowired
    private lateinit var dsl: DSLContext

    @Autowired
    private lateinit var writer: BidNoticeResultRecheckSnapshotWriter

    @Autowired
    private lateinit var completionCoordinator: BidNoticeResultRecheckCompletionCoordinator

    @Autowired
    private lateinit var stateStore: BidNoticeResultRecheckStateStore

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var clock: Clock

    @Test
    fun `result 상태별로 필요한 재확인 phase와 완료 상태를 생성한다`() {
        val unpublishedNotice = insertNotice("STATE-NOT-PUBLISHED")
        val openedNotice = insertNotice("STATE-OPENED")
        val awardedNotice = insertNotice("STATE-AWARDED")
        val unsuccessfulNotice = insertNotice("STATE-UNSUCCESSFUL")
        val unpublished = insertResult(unpublishedNotice, "NOT_PUBLISHED")
        val opened = insertResult(openedNotice, "OPENED")
        val awarded = insertResult(awardedNotice, "AWARDED")
        val unsuccessful = insertResult(unsuccessfulNotice, "UNSUCCESSFUL")
        jdbcTemplate.update("UPDATE bid_notice_results SET planned_open_at = ? WHERE id = ?", NOW.minusMinutes(10), unpublished)
        jdbcTemplate.update(
            "UPDATE bid_notice_results SET actual_open_at = ? WHERE id IN (?, ?, ?)",
            NOW.minusHours(1),
            opened,
            awarded,
            unsuccessful,
        )

        stateStore.ensureResultStates(listOf(unpublishedNotice, openedNotice, awardedNotice, unsuccessfulNotice), NOW)
        stateStore.ensureResultStates(listOf(unpublishedNotice, openedNotice), NOW)

        assertThat(recheckRows(unpublishedNotice)).containsExactly("OPENING_RESULT:ACTIVE")
        assertThat(recheckRows(openedNotice)).containsExactly("FINAL_AWARD:ACTIVE", "OPENING_RESULT:COMPLETED")
        assertThat(recheckRows(awardedNotice)).containsExactly("FINAL_AWARD:COMPLETED", "OPENING_RESULT:COMPLETED")
        assertThat(recheckRows(unsuccessfulNotice)).containsExactly("OPENING_RESULT:COMPLETED")
        assertThat(stateStore.findStates(emptyList())).isEmpty()
        assertThat(stateStore.findNotices(emptyList())).isEmpty()
        stateStore.ensureResultStates(emptyList(), NOW)
        val completedState =
            BidNoticeResultCompletionRecheckState(
                0,
                awardedNotice,
                awarded,
                BidNoticeResultRecheckPhase.FINAL_AWARD,
                BidNoticeResultRecheckStatus.COMPLETED,
                NOW.minusHours(1),
                BidNoticeResultStatus.AWARDED,
            )
        stateStore.advance(completedState, NOW)
        stateStore.complete(completedState, NOW)
        val invalidActiveState =
            completedState.copy(
                status = BidNoticeResultRecheckStatus.ACTIVE,
                baseOpenAt = null,
                resultStatus = BidNoticeResultStatus.OPENED,
            )
        assertThat(assertThrows<MateException> { stateStore.advance(invalidActiveState, NOW) }.errorCode)
            .isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `공고 개찰시각 생성 변경 소진 취소가 recheck lifecycle에 반영된다`() {
        val noticeId = insertNotice("LIFE")
        val initialOpen = NOW.minusHours(1)

        lifecycle.synchronizeAppliedNotices(listOf(command("LIFE", initialOpen)), NOW)
        assertThat(state(noticeId, "recheck_status")).isEqualTo("ACTIVE")
        val initialBase = state(noticeId, "base_open_at")

        lifecycle.synchronizeAppliedNotices(listOf(command("LIFE", initialOpen.plusMinutes(20))), NOW.plusMinutes(1))
        assertThat(state(noticeId, "base_open_at")).isNotEqualTo(initialBase)

        lifecycle.synchronizeAppliedNotices(listOf(command("LIFE", NOW.minusDays(31))), NOW)
        assertThat(state(noticeId, "recheck_status")).isEqualTo("EXHAUSTED")
        assertThat(state(noticeId, "next_check_at")).isNull()

        lifecycle.synchronizeAppliedNotices(
            listOf(command("LIFE", NOW.minusDays(31), BidNoticeStatus.CANCELLED)),
            NOW.plusMinutes(2),
        )
        assertThat(state(noticeId, "recheck_status")).isEqualTo("COMPLETED")
        assertThat(state(noticeId, "completed_at")).isNotNull()
    }

    @Test
    fun `due selector는 공고별 state와 활성 result를 결정 순서로 묶는다`() {
        val laterNotice = insertNotice("DUE-B")
        val earlierNotice = insertNotice("DUE-A")
        val resultId = insertResult(earlierNotice)
        insertState(laterNotice, NOW.minusMinutes(1))
        insertState(earlierNotice, NOW.minusMinutes(2))

        val groups = adapter.lockAndFindDueGroups(NOW, 10)

        assertThat(groups.map { it.bidNoticeId }).containsExactly(earlierNotice, laterNotice)
        assertThat(groups.first().activeBidResultIds).containsExactly(resultId)
        assertThat(groups.first().phase).isEqualTo(BidNoticeResultRecheckPhase.OPENING_RESULT)
    }

    @Test
    fun `밀린 개찰 확인이 많아도 전체 수의 4분의 1은 최종 낙찰을 확인한다`() {
        val openingNotices = (1..10).map { insertNotice("SHARE-OPENING-$it") }
        openingNotices.forEach { insertState(it, NOW.minusDays(1)) }
        val awardNotices = (1..3).map { insertNotice("SHARE-AWARD-$it") }
        awardNotices.forEach { insertResultState(it, insertResult(it), "FINAL_AWARD") }

        val groups = adapter.lockAndFindDueGroups(NOW, 8)

        assertThat(groups.map { it.bidNoticeId }).containsExactlyElementsOf(openingNotices.take(6) + awardNotices.take(2))
        assertThat(groups.takeLast(2).map { it.phase }).containsOnly(BidNoticeResultRecheckPhase.FINAL_AWARD)
    }

    @Test
    fun `한쪽 확인만 밀려 있으면 남은 자리를 모두 쓴다`() {
        val awardNotices = (1..4).map { insertNotice("FILL-AWARD-$it") }
        awardNotices.forEach { insertResultState(it, insertResult(it), "FINAL_AWARD") }

        assertThat(adapter.lockAndFindDueGroups(NOW, 4).map { it.bidNoticeId }).containsExactlyElementsOf(awardNotices)

        jdbcTemplate.update("UPDATE bid_notice_result_recheck_states SET next_check_at = ?", NOW.plusDays(1))
        val openingNotices = (1..4).map { insertNotice("FILL-OPENING-$it") }
        openingNotices.forEach { insertState(it, NOW.minusMinutes(1)) }

        assertThat(adapter.lockAndFindDueGroups(NOW, 4).map { it.bidNoticeId }).containsExactlyElementsOf(openingNotices)
    }

    @Test
    fun `후보를 읽은 뒤 최종 낙찰 확인이 미뤄진 공고는 낙찰 자리를 쓰지 않는다`() {
        val openingNotices = (1..4).map { insertNotice("POSTPONED-OPENING-$it") }
        openingNotices.forEach { insertState(it, NOW.minusDays(1)) }
        val postponedNotice = insertNotice("POSTPONED-BOTH")
        insertState(postponedNotice, NOW.minusMinutes(1))
        val postponedAward = insertResultState(postponedNotice, insertResult(postponedNotice), "FINAL_AWARD")
        val awardNotice = insertNotice("POSTPONED-AWARD")
        insertResultState(awardNotice, insertResult(awardNotice), "FINAL_AWARD")
        // 후보를 읽은 뒤 첫 공고를 잠그기 직전에 다른 작업이 낙찰 확인을 미룬 상황을 만든다.
        var postponed = false
        val listener =
            ExecuteListener.onExecuteStart { context ->
                if (!postponed && context.sql()?.contains("pg_try_advisory_xact_lock") == true) {
                    postponed = true
                    jdbcTemplate.update(
                        "UPDATE bid_notice_result_recheck_states SET next_check_at = ? WHERE id = ?",
                        NOW.plusDays(1),
                        postponedAward,
                    )
                }
            }
        val selector = BidNoticeResultRecheckDueSelector(dsl.configuration().deriveAppending(listener).dsl())

        val groups = selector.lockAndFind(NOW, 4)

        assertThat(postponed).isTrue()
        assertThat(groups.map { it.bidNoticeId }).containsExactlyElementsOf(openingNotices.take(3) + awardNotice)
    }

    @Test
    fun `취소되거나 삭제된 공고의 재확인은 고르지 않고 끝낸다`() {
        val openNotice = insertNotice("DUE-OPEN")
        val cancelledNotice = insertNotice("DUE-CANCELLED")
        val deletedNotice = insertNotice("DUE-DELETED")
        listOf(openNotice, cancelledNotice, deletedNotice).forEach { insertState(it, NOW.minusMinutes(1)) }
        jdbcTemplate.update("UPDATE bid_notices SET status = 'CANCELLED' WHERE id = ?", cancelledNotice)
        jdbcTemplate.update("UPDATE bid_notices SET deleted_at = ? WHERE id = ?", NOW, deletedNotice)

        val groups = adapter.lockAndFindDueGroups(NOW, 10)

        assertThat(groups.map { it.bidNoticeId }).containsExactly(openNotice)
        assertThat(state(cancelledNotice, "recheck_status")).isEqualTo("COMPLETED")
        assertThat(state(deletedNotice, "recheck_status")).isEqualTo("COMPLETED")
    }

    @Test
    fun `한 공고의 재확인과 취소 공고는 전용 인덱스로 찾는다`() {
        // 표가 작으면 통째로 읽는 편이 싸므로, 인덱스를 쓸 수 있는 식인지만 본다.
        jdbcTemplate.execute("SET LOCAL enable_seqscan = off")

        assertThat(dsl.explain(dueSelector.dueStates(1, NOW)).plan()).contains("idx_bn_result_recheck_active_notice")
        assertThat(dsl.explain(dueSelector.unavailableNoticeIds()).plan()).contains("idx_bid_notices_unavailable")
        // 상태가 고정값이어야 PostgreSQL이 실행계획을 재사용할 때도 부분 인덱스를 쓴다.
        assertThat(dueSelector.dueStates(1, NOW).sql).contains("'ACTIVE'")
        assertThat(dueSelector.unavailableNoticeIds().sql).contains("'CANCELLED'")
    }

    @Test
    fun `snapshot writer는 target result reservation marker를 저장하고 reader가 그대로 복원한다`() {
        val runId = insertRun("SNAPSHOT")
        val noticeId = insertNotice("SNAPSHOT")
        insertResult(noticeId)
        insertState(noticeId, NOW.minusMinutes(1))
        val group = adapter.lockAndFindDueGroups(NOW, 1).single()

        val targets =
            adapter.insertSnapshot(
                BidNoticeResultRecheckSnapshotInsertCommand(
                    runId,
                    1,
                    listOf(BidNoticeResultRecheckTargetInsertItem(group, SUMMARY_OPERATION, "direct-snapshot")),
                    NOW,
                ),
            )

        assertThat(targets).hasSize(1)
        assertThat(targets.single().reservedStateCount).isEqualTo(1)
        assertThat(adapter.lockAndFindDueGroups(NOW, 1)).isEmpty()
        val restored = requireNotNull(adapter.findRunByKey("SNAPSHOT"))
        assertThat(restored.requestedLimit).isEqualTo(1)
        assertThat(restored.selectedTargetCount).isEqualTo(1)
        assertThat(restored.selectedRecheckStateCount).isEqualTo(1)
        assertThat(restored.targets.single().requestKey).isEqualTo("direct-snapshot")
    }

    @Test
    fun `0건 snapshot marker는 정상 저장하지만 잘못된 limit은 C006이다`() {
        val runId = insertRun("ZERO")

        assertThat(writer.insert(BidNoticeResultRecheckSnapshotInsertCommand(runId, 10, emptyList(), NOW))).isEmpty()
        assertThat(requireNotNull(adapter.findRunByKey("ZERO")).selectedTargetCount).isZero()

        val exception =
            assertThrows<MateException> {
                writer.insert(BidNoticeResultRecheckSnapshotInsertCommand(runId, 0, emptyList(), NOW))
            }
        assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
    }

    @Test
    fun `개찰 완료 result 예약은 operation 완료 시 recheck 상태를 완료로 수렴시킨다`() {
        val runId = insertRun("COMPLETE-RESULT")
        val noticeId = insertNotice("COMPLETE-RESULT")
        val resultId = insertResult(noticeId)
        jdbcTemplate.update("UPDATE bid_notice_results SET actual_open_at = ? WHERE id = ?", NOW.minusHours(1), resultId)
        val stateId = insertResultState(noticeId, resultId, "OPENING_RESULT")
        val group = adapter.lockAndFindDueGroups(NOW, 1).single()
        adapter.insertSnapshot(
            BidNoticeResultRecheckSnapshotInsertCommand(
                runId,
                1,
                listOf(BidNoticeResultRecheckTargetInsertItem(group, SUMMARY_OPERATION, "complete-result")),
                NOW,
            ),
        )

        completionCoordinator.apply(runId, listOf(reservation(runId)), NOW.plusMinutes(1))

        assertThat(recheckState(stateId, "recheck_status")).isEqualTo("COMPLETED")
        assertThat(recheckState(stateId, "completed_at")).isNotNull()
    }

    @Test
    fun `여러 공고의 예약 상태를 함께 읽어 각각 완료로 수렴시킨다`() {
        val runId = insertRun("BATCH-COMPLETE-RESULT")
        val stateIds =
            listOf("BATCH-A", "BATCH-B").map { key ->
                val noticeId = insertNotice(key)
                val resultId = insertResult(noticeId)
                jdbcTemplate.update("UPDATE bid_notice_results SET actual_open_at = ? WHERE id = ?", NOW.minusHours(1), resultId)
                insertResultState(noticeId, resultId, "OPENING_RESULT")
            }
        val groups = adapter.lockAndFindDueGroups(NOW, 2)
        adapter.insertSnapshot(
            BidNoticeResultRecheckSnapshotInsertCommand(
                runId,
                2,
                groups.mapIndexed { index, group ->
                    BidNoticeResultRecheckTargetInsertItem(group, SUMMARY_OPERATION, "batch-complete-result-$index")
                },
                NOW,
            ),
        )

        completionCoordinator.apply(runId, reservations(runId), NOW.plusMinutes(1))

        assertThat(stateIds.map { recheckState(it, "recheck_status") }).containsOnly("COMPLETED")
    }

    @Test
    fun `외부 호출 실패 target 예약은 공식 0건으로 완료하지 않고 다음 slot으로 전진한다`() {
        val runId = insertRun("TECHNICAL-FAILURE")
        val noticeId = insertNotice("TECHNICAL-FAILURE")
        val stateId = insertState(noticeId, NOW.minusMinutes(1))
        val group = adapter.lockAndFindDueGroups(NOW, 1).single()
        val target =
            adapter
                .insertSnapshot(
                    BidNoticeResultRecheckSnapshotInsertCommand(
                        runId,
                        1,
                        listOf(BidNoticeResultRecheckTargetInsertItem(group, SUMMARY_OPERATION, "technical-failure")),
                        NOW,
                    ),
                ).single()
        val failureEventId =
            id(
                """
                INSERT INTO bid_notice_result_collection_failure_events
                    (target_id, direct_request_key, failed_page_no, error_type, error_code,
                     error_message, retryable, failed_at)
                VALUES (?, 'technical-failure', 1, 'HTTP', 'HTTP_500', 'external failure', true, ?)
                RETURNING id
                """.trimIndent(),
                target.targetId,
                NOW,
            )
        jdbcTemplate.update(
            "UPDATE bid_notice_result_collection_targets SET outcome = 'EXTERNAL_FAILED', external_failure_event_id = ?, resolved_at = ?, updated_at = ? WHERE id = ?",
            failureEventId,
            NOW,
            NOW,
            target.targetId,
        )

        completionCoordinator.apply(runId, listOf(reservation(runId)), NOW.plusMinutes(1))

        assertThat(recheckState(stateId, "recheck_status")).isEqualTo("ACTIVE")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT next_check_at FROM bid_notice_result_recheck_states WHERE id = ?",
                OffsetDateTime::class.java,
                stateId,
            ),
        ).isAfter(NOW)
    }

    @Test
    fun `정기 재확인의 상세 외부 호출 실패는 같은 공고의 예약을 다음 slot으로 전진시킨다`() {
        val runId = insertRun("DETAIL-EXTERNAL-FAILURE")
        val noticeId = insertNotice("DETAIL-EXT-FAIL")
        val resultId = insertResult(noticeId, "REBID")
        jdbcTemplate.update("UPDATE bid_notice_results SET actual_open_at = ? WHERE id = ?", NOW.minusHours(1), resultId)
        val stateId = insertResultState(noticeId, resultId, "OPENING_RESULT")
        val group = adapter.lockAndFindDueGroups(NOW, 1).single()
        adapter.insertSnapshot(
            BidNoticeResultRecheckSnapshotInsertCommand(
                runId,
                1,
                listOf(BidNoticeResultRecheckTargetInsertItem(group, SUMMARY_OPERATION, "detail-external-failure")),
                NOW,
            ),
        )
        insertExternalFailedDetailTarget(runId, noticeId, resultId, "DETAIL-EXTERNAL-FAILURE")

        completionCoordinator.apply(runId, listOf(reservation(runId)), NOW.plusMinutes(1))

        assertThat(recheckState(stateId, "recheck_status")).isEqualTo("ACTIVE")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT next_check_at FROM bid_notice_result_recheck_states WHERE id = ?",
                OffsetDateTime::class.java,
                stateId,
            ),
        ).isAfter(NOW)
    }

    @Test
    fun `수동 수집의 terminal 결과 상세 Job 실패는 완료된 재확인 상태를 다시 예약한다`() {
        val runId = insertRun("DETAIL-JOB-FAILURE")
        val noticeId = insertNotice("DETAIL-JOB-FAILURE")
        val resultId = insertResult(noticeId, "REBID")
        jdbcTemplate.update("UPDATE bid_notice_results SET actual_open_at = ? WHERE id = ?", NOW.minusHours(1), resultId)
        insertFailedJobDetailTarget(runId, noticeId, resultId, "DETAIL-JOB-FAILURE")

        completionCoordinator.apply(runId, emptyList(), NOW.plusMinutes(1))

        val state =
            jdbcTemplate.queryForMap(
                "SELECT * FROM bid_notice_result_recheck_states WHERE bid_result_id = ? AND phase = 'OPENING_RESULT'",
                resultId,
            )
        assertThat(state["recheck_status"]).isEqualTo("ACTIVE")
        assertThat(state["completed_at"]).isNull()
        assertThat(state["next_check_at"]).isNotNull()
    }

    @Test
    fun `notice binding 상세 실패는 immutable target-result 연결을 통해 낙찰 재확인을 전진시킨다`() {
        val runId = insertRun("LINKED-DETAIL-FAILURE")
        val noticeId = insertNotice("LINKED-DETAIL")
        val resultId = insertResult(noticeId, "OPENED")
        jdbcTemplate.update("UPDATE bid_notice_results SET actual_open_at = ? WHERE id = ?", NOW.minusHours(1), resultId)
        val stateId = insertResultState(noticeId, resultId, "FINAL_AWARD")
        val targetId =
            id(
                """
                INSERT INTO bid_notice_result_collection_targets
                    (collection_run_id, target_stage, source_operation, bid_notice_id, business_type,
                     direct_request_key, outcome)
                VALUES (?, 'DETAIL', 'GET_SCSBID_LIST_STTUS_CNSTWK', ?, 'CONSTRUCTION', ?, 'PENDING')
                RETURNING id
                """.trimIndent(),
                runId,
                noticeId,
                "linked-detail-$runId",
            )
        jdbcTemplate.update(
            "INSERT INTO bid_notice_result_collection_target_results (target_id, bid_notice_id, bid_result_id) VALUES (?, ?, ?)",
            targetId,
            noticeId,
            resultId,
        )
        val failureId =
            id(
                """
                INSERT INTO bid_notice_result_collection_failure_events
                    (target_id, direct_request_key, failed_page_no, error_type, error_code,
                     error_message, retryable, failed_at)
                VALUES (?, ?, 1, 'HTTP', 'HTTP_500', 'external failure', true, ?)
                RETURNING id
                """.trimIndent(),
                targetId,
                "linked-detail-$runId",
                NOW,
            )
        jdbcTemplate.update(
            "UPDATE bid_notice_result_collection_targets SET outcome = 'EXTERNAL_FAILED', external_failure_event_id = ?, resolved_at = ? WHERE id = ?",
            failureId,
            NOW,
            targetId,
        )

        completionCoordinator.apply(runId, emptyList(), NOW.plusMinutes(1))

        assertThat(recheckState(stateId, "recheck_status")).isEqualTo("ACTIVE")
        assertThat(recheckState(stateId, "next_check_at")).isNotNull()
    }

    private fun command(
        key: String,
        openAt: OffsetDateTime,
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
    ) = BidNoticeUpsertCommand(
        bidNtceNo = key,
        bidNtceOrd = "000",
        sourceVersionAt = NOW,
        noticeName = key,
        status = status,
        openDate = openAt.atZoneSameInstant(clock.zone).toLocalDateTime(),
    )

    private fun insertNotice(key: String): Long =
        id(
            """
            INSERT INTO bid_notices (bid_ntce_no, bid_ntce_ord, notice_name, bid_type, status)
            VALUES (?, '000', ?, 'CONSTRUCTION', 'NORMAL')
            RETURNING id
            """.trimIndent(),
            key,
            key,
        )

    private fun insertResult(
        noticeId: Long,
        status: String = "OPENED",
    ): Long =
        id(
            """
            INSERT INTO bid_notice_results (bid_notice_id, bid_clsfc_no, rbid_no, result_status)
            VALUES (?, '1', '001', ?)
            RETURNING id
            """.trimIndent(),
            noticeId,
            status,
        )

    private fun insertExternalFailedDetailTarget(
        runId: Long,
        noticeId: Long,
        resultId: Long,
        key: String,
    ) {
        val requestKey = "$key-target"
        val targetId = insertDetailTarget(runId, noticeId, resultId, requestKey)
        val failureEventId =
            id(
                """
                INSERT INTO bid_notice_result_collection_failure_events
                    (target_id, direct_request_key, failed_page_no, error_type, error_code,
                     error_message, retryable, failed_at)
                VALUES (?, ?, 1, 'HTTP', 'HTTP_500', 'external failure', true, ?)
                RETURNING id
                """.trimIndent(),
                targetId,
                requestKey,
                NOW,
            )
        jdbcTemplate.update(
            "UPDATE bid_notice_result_collection_targets SET outcome = 'EXTERNAL_FAILED', external_failure_event_id = ?, resolved_at = ?, updated_at = ? WHERE id = ?",
            failureEventId,
            NOW,
            NOW,
            targetId,
        )
    }

    private fun insertFailedJobDetailTarget(
        runId: Long,
        noticeId: Long,
        resultId: Long,
        key: String,
    ) {
        val requestKey = "$key-target"
        val targetId = insertDetailTarget(runId, noticeId, resultId, requestKey)
        val jobId =
            id(
                """
                INSERT INTO nara_source_payload_processing_jobs
                    (payload_type, request_key, collection_run_id, collection_operation, page_no, status)
                VALUES ('BID_RESULT', ?, ?, 'BID_RESULT', 1, 'FAILED')
                RETURNING id
                """.trimIndent(),
                "$key-job",
                runId,
            )
        id(
            """
            INSERT INTO bid_notice_result_source_payloads
                (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                 request_params, payload_json, fetched_at, collection_run_id, collection_operation,
                 page_no, collection_target_id, target_page_count, item_count)
            VALUES (?, ?, 'NARA', ?, 'BID_NOTICE', 'CONSTRUCTION', '{}'::jsonb, '{}'::jsonb,
                    ?, ?, 'BID_RESULT', 1, ?, 1, 1)
            RETURNING id
            """.trimIndent(),
            jobId,
            "$key-payload",
            DETAIL_OPERATION,
            NOW,
            runId,
            targetId,
        )
        jdbcTemplate.update(
            "UPDATE bid_notice_result_collection_targets SET expected_payload_count = 1, outcome = 'SOURCE_RECEIVED', resolved_at = ?, updated_at = ? WHERE id = ?",
            NOW,
            NOW,
            targetId,
        )
    }

    private fun insertDetailTarget(
        runId: Long,
        noticeId: Long,
        resultId: Long,
        requestKey: String,
    ): Long =
        id(
            """
            INSERT INTO bid_notice_result_collection_targets
                (collection_run_id, target_stage, source_operation, bid_notice_id, bid_result_id,
                 business_type, direct_request_key, outcome)
            VALUES (?, 'DETAIL', ?, ?, ?, 'CONSTRUCTION', ?, 'PENDING')
            RETURNING id
            """.trimIndent(),
            runId,
            DETAIL_OPERATION,
            noticeId,
            resultId,
            requestKey,
        )

    private fun insertState(
        noticeId: Long,
        nextCheckAt: OffsetDateTime,
    ): Long =
        id(
            """
            INSERT INTO bid_notice_result_recheck_states
                (bid_notice_id, phase, recheck_status, base_open_at, next_check_at)
            VALUES (?, 'OPENING_RESULT', 'ACTIVE', ?, ?)
            RETURNING id
            """.trimIndent(),
            noticeId,
            NOW.minusHours(1),
            nextCheckAt,
        )

    private fun insertResultState(
        noticeId: Long,
        resultId: Long,
        phase: String,
    ): Long =
        id(
            """
            INSERT INTO bid_notice_result_recheck_states
                (bid_notice_id, bid_result_id, phase, recheck_status, base_open_at, next_check_at)
            VALUES (?, ?, ?, 'ACTIVE', ?, ?)
            RETURNING id
            """.trimIndent(),
            noticeId,
            resultId,
            phase,
            NOW.minusHours(1),
            NOW.minusMinutes(1),
        )

    private fun reservation(runId: Long): BidNoticeResultReservationRecord = reservations(runId).single()

    private fun reservations(runId: Long): List<BidNoticeResultReservationRecord> =
        jdbcTemplate.query(
            """
            SELECT id, recheck_state_id, target_id, bid_notice_id
            FROM bid_notice_result_recheck_state_reservations
            WHERE collection_run_id = ? AND released_at IS NULL
            ORDER BY id
            """.trimIndent(),
            { rs, _ -> BidNoticeResultReservationRecord(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)) },
            runId,
        )

    private fun recheckState(
        stateId: Long,
        column: String,
    ): Any? = jdbcTemplate.queryForMap("SELECT * FROM bid_notice_result_recheck_states WHERE id = ?", stateId)[column]

    private fun insertRun(key: String): Long {
        val runId =
            id(
                """
                INSERT INTO nara_collection_runs
                    (collection_run_key, collection_mode, window_start, window_end, status)
                VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING')
                RETURNING id
                """.trimIndent(),
                key,
                NOW.minusHours(1),
                NOW,
            )
        jdbcTemplate.update(
            "INSERT INTO nara_collection_run_operations (collection_run_id, operation, status) VALUES (?, 'BID_RESULT', 'PENDING')",
            runId,
        )
        return runId
    }

    private fun state(
        noticeId: Long,
        column: String,
    ): Any? = jdbcTemplate.queryForMap("SELECT * FROM bid_notice_result_recheck_states WHERE bid_notice_id = ?", noticeId)[column]

    private fun recheckRows(noticeId: Long): List<String> =
        jdbcTemplate.queryForList(
            "SELECT phase || ':' || recheck_status FROM bid_notice_result_recheck_states WHERE bid_notice_id = ? ORDER BY phase",
            String::class.java,
            noticeId,
        )

    private fun id(
        sql: String,
        vararg args: Any,
    ): Long = requireNotNull(jdbcTemplate.queryForObject(sql, Long::class.java, *args))

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val SUMMARY_OPERATION = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
        const val DETAIL_OPERATION = "GET_OPENG_RESULT_LIST_INFO_REBID"
    }
}
