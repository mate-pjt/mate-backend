package kr.co.mate.mate_api.adapter.out.persistence.bidresult

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultOtherWinnerPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultProjectionPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.BidNoticeResultSummaryDiscoveryPort
import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultOtherWinner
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
    private lateinit var otherWinnerPort: BidNoticeResultOtherWinnerPort

    @Autowired
    private lateinit var port: BidNoticeResultProjectionPort

    @Autowired
    private lateinit var discoveryPort: BidNoticeResultSummaryDiscoveryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `scalar 원문은 최신성 및 fingerprint 계약에 따라 반영 멱등 무시 충돌을 구분한다`() {
        val fixture = fixture("LATEST")
        val first = opening(fixture, VERSION, FP_A, "최초")

        assertOutcome(port.apply(first), BidNoticeResultProjectionApplyResult.APPLIED, emptySet())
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
        assertOutcome(port.apply(first), BidNoticeResultProjectionApplyResult.DUPLICATE, emptySet())
        assertOutcome(
            port.apply(opening(fixture, VERSION.minusSeconds(1), FP_B, "과거")),
            BidNoticeResultProjectionApplyResult.SUPERSEDED,
            emptySet(),
        )
        assertOutcome(
            port.apply(opening(fixture, VERSION.plusSeconds(1), FP_B, "최신")),
            BidNoticeResultProjectionApplyResult.APPLIED,
            emptySet(),
        )
        assertThrows<NaraSourcePayloadJobPermanentException> {
            port.apply(opening(fixture, VERSION.plusSeconds(1), FP_A, "충돌"))
        }

        assertThat(status(fixture.resultId)).isEqualTo("OPENED")
        assertThat(message(fixture.resultId)).isEqualTo("최신")
    }

    @Test
    fun `입력일시가 같아도 나중에 받은 개찰 요약의 바뀐 안내 문구를 반영한다`() {
        val changes =
            listOf(
                "개찰완료" to null,
                "개찰완료" to "낙찰자없음",
                "낙찰자없음" to "본 건은 낙찰자없음이 초기화되었습니다. 사유 : 외부재정 반려",
            )
        changes.forEachIndexed { index, (before, after) ->
            val fixture = fixture("NOTE-$index")
            port.apply(opening(fixture, VERSION, FP_A, before))
            val later = fixture.copy(payloadId = summaryPayload(fixture, NOW.plusDays(1)))

            assertOutcome(
                port.apply(opening(later, VERSION, FP_B, after)),
                BidNoticeResultProjectionApplyResult.APPLIED,
                emptySet(),
            )

            assertThat(message(fixture.resultId)).isEqualTo(after)
            assertOutcome(
                port.apply(opening(later, VERSION, FP_B, after)),
                BidNoticeResultProjectionApplyResult.DUPLICATE,
                emptySet(),
            )
        }
    }

    @Test
    fun `결과가 확정된 뒤 안내 문구만 바뀌면 확정된 결과를 두고 문구만 바꾼다`() {
        listOf("AWARDED", "UNSUCCESSFUL", "REBID").forEach { confirmed ->
            val fixture = fixture("NOTE-$confirmed")
            port.apply(opening(fixture, VERSION, FP_A, "개찰완료"))
            jdbc.update("UPDATE bid_notice_results SET result_status = ?, winner_name = '낙찰사' WHERE id = ?", confirmed, fixture.resultId)
            val later = fixture.copy(payloadId = summaryPayload(fixture, NOW.plusDays(1)))

            assertOutcome(
                port.apply(opening(later, VERSION, FP_B, null)),
                BidNoticeResultProjectionApplyResult.APPLIED,
                emptySet(),
            )

            assertThat(message(fixture.resultId)).isNull()
            assertThat(status(fixture.resultId)).isEqualTo(confirmed)
            assertThat(
                jdbc.queryForObject("SELECT winner_name FROM bid_notice_results WHERE id = ?", String::class.java, fixture.resultId),
            ).isEqualTo("낙찰사")
        }
    }

    @Test
    fun `입력일시가 오래돼 무시한 응답을 더 늦게 받았어도 바뀐 안내 문구를 반영한다`() {
        val fixture = fixture("NOTE-OUTDATED")
        setInputAt(fixture.payloadId, "2026-08-12 11:00:00")
        port.apply(opening(fixture, VERSION, FP_A, "처음 문구"))
        val corrected = fixture.copy(payloadId = summaryPayload(fixture, NOW.plusDays(1)))
        val outdated = fixture.copy(payloadId = summaryPayload(fixture, NOW.plusDays(2)))
        setInputAt(outdated.payloadId, "2026-08-12 10:00:00")
        val ignored = opening(outdated, VERSION.minusHours(1), FP_B, "예전 문구")
        assertOutcome(port.apply(ignored), BidNoticeResultProjectionApplyResult.SUPERSEDED, emptySet())
        discoveryPort.record(ignored)

        assertOutcome(
            port.apply(opening(corrected, VERSION, FP_B, "바뀐 문구")),
            BidNoticeResultProjectionApplyResult.APPLIED,
            emptySet(),
        )

        assertThat(message(fixture.resultId)).isEqualTo("바뀐 문구")
    }

    @Test
    fun `입력일시가 같은 개찰 요약은 먼저 받은 응답이 늦게 처리돼도 최신 문구를 덮지 않는다`() {
        val fixture = fixture("NOTE-LATE")
        val latest = fixture.copy(payloadId = summaryPayload(fixture, NOW.plusDays(1)))
        port.apply(opening(latest, VERSION, FP_A, "최신"))

        assertOutcome(
            port.apply(opening(fixture, VERSION, FP_B, "먼저 받은 문구")),
            BidNoticeResultProjectionApplyResult.SUPERSEDED,
            emptySet(),
        )

        assertThat(message(fixture.resultId)).isEqualTo("최신")
    }

    @Test
    fun `같은 내용을 다시 확인한 뒤에는 그보다 먼저 받은 다른 문구를 반영하지 않는다`() {
        // 수집 코드는 공백만 다르거나 24시로 적은 입력일시도 같은 시각으로 읽는다.
        val sameInputs =
            listOf(
                "2026-08-12 11:00:00" to " 2026-08-12  11:00:00 ",
                "2026-08-13 00:00:00" to "2026-08-12 24:00:00",
            )
        val containers = listOf<(String) -> String>({ "[$it]" }, { """{"item": [$it]}""" }, { """{"item": $it}""" })
        val cases = sameInputs.flatMap { inputs -> containers.map { inputs to it } }
        cases.forEachIndexed { index, (inputs, container) ->
            val (inputAt, sameInputAt) = inputs
            val version = OffsetDateTime.parse(inputAt.replace(" ", "T") + "+09:00")
            val fixture = fixture("NOTE-CONFIRMED-$index")
            setInputAt(fixture.payloadId, inputAt, container)
            val between = fixture.copy(payloadId = summaryPayload(fixture, NOW.plusDays(1)))
            val confirmed = fixture.copy(payloadId = summaryPayload(fixture, NOW.plusDays(2)))
            setInputAt(confirmed.payloadId, sameInputAt, container)
            listOf(fixture, confirmed).forEach { source ->
                val command = opening(source, version, FP_A, "확인된 문구")
                port.apply(command)
                discoveryPort.record(command)
            }

            assertOutcome(
                port.apply(opening(between, version, FP_B, "사이에 받은 문구")),
                BidNoticeResultProjectionApplyResult.SUPERSEDED,
                emptySet(),
            )

            assertThat(message(fixture.resultId)).isEqualTo("확인된 문구")
        }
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

        assertOutcome(port.applyNoRows(command), BidNoticeResultProjectionApplyResult.APPLIED, emptySet())
        assertThat(status(fixture.resultId)).isEqualTo("AWARD_PENDING")
        assertThat(status(awardedId)).isEqualTo("AWARDED")
        assertOutcome(
            port.applyNoRows(command.copy(bidResultIds = emptyList())),
            BidNoticeResultProjectionApplyResult.APPLIED,
            emptySet(),
        )
    }

    @Test
    fun `함께 낙찰된 업체를 저장하고 한 곳으로 정정되면 이전 업체를 남기지 않는다`() {
        val fixture = fixture("MULTI-AWARD", FINAL_AWARD)
        val winners =
            listOf("둘째 낙찰사", "셋째 낙찰사").map {
                BidNoticeResultOtherWinner(it, "2222222222", null, null, null, BigDecimal("870"), BigDecimal("87.971"), null)
            }

        otherWinnerPort.replace(fixture.key, winners, NOW)
        assertThat(otherWinnerNames(fixture.resultId)).containsExactly("둘째 낙찰사", "셋째 낙찰사")

        otherWinnerPort.replace(fixture.key, emptyList(), NOW)
        assertThat(otherWinnerNames(fixture.resultId)).isEmpty()
    }

    private fun otherWinnerNames(resultId: Long): List<String?> =
        jdbc.queryForList(
            "SELECT winner_name FROM bid_notice_result_other_winners WHERE bid_result_id = ? ORDER BY winner_order",
            String::class.java,
            resultId,
        )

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
        assertOutcome(port.apply(award), BidNoticeResultProjectionApplyResult.APPLIED, emptySet())
        assertThat(status(awardFixture.resultId)).isEqualTo("AWARDED")
        assertThat(
            jdbc.queryForObject("SELECT winner_name FROM bid_notice_results WHERE id = ?", String::class.java, awardFixture.resultId),
        ).isEqualTo("낙찰사")

        val failingFixture = fixture("FAILING", FAILING)
        assertOutcome(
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
            BidNoticeResultProjectionApplyResult.APPLIED,
            emptySet(),
        )
        assertThat(status(failingFixture.resultId)).isEqualTo("UNSUCCESSFUL")

        val rebidFixture = fixture("REBID", REBID)
        jdbc.update("UPDATE bid_notice_results SET result_status = 'UNSUCCESSFUL' WHERE id = ?", rebidFixture.resultId)
        val nextKey = BidNoticeResultExecutionKey(rebidFixture.noticeId, "1", "002")
        assertOutcome(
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
            BidNoticeResultProjectionApplyResult.APPLIED,
            emptySet(),
        )
        assertThat(status(rebidFixture.resultId)).isEqualTo("REBID")
        assertThat(
            jdbc.queryForObject(
                "SELECT result_status FROM bid_notice_results WHERE bid_notice_id = ? AND rbid_no = '002'",
                String::class.java,
                rebidFixture.noticeId,
            ),
        ).isEqualTo("NOT_PUBLISHED")
    }

    @Test
    fun `신규 또는 미공개 실행이 공개 상태가 될 때만 해당 결과 ID를 반환한다`() {
        listOf("OPENED", "AWARDED", "UNSUCCESSFUL", "REBID").forEachIndexed { index, expectedStatus ->
            val fixture = fixture("NEW-$expectedStatus-$index", operationFor(expectedStatus))
            val newExecution = fixture.copy(key = fixture.key.copy(bidClassificationNo = "NEW-$index"))

            val outcome = port.apply(publicCommand(newExecution, expectedStatus, VERSION.plusSeconds(index.toLong())))
            val resultId = activeResultId(newExecution.key)

            assertOutcome(outcome, BidNoticeResultProjectionApplyResult.APPLIED, setOf(resultId))
            assertThat(status(resultId)).isEqualTo(expectedStatus)
        }

        listOf("OPENED", "AWARDED", "UNSUCCESSFUL", "REBID").forEachIndexed { index, expectedStatus ->
            val fixture = fixture("EXISTING-$expectedStatus-$index", operationFor(expectedStatus))
            jdbc.update("UPDATE bid_notice_results SET result_status = 'NOT_PUBLISHED' WHERE id = ?", fixture.resultId)

            val outcome = port.apply(publicCommand(fixture, expectedStatus, VERSION.plusMinutes(index.toLong())))

            assertOutcome(outcome, BidNoticeResultProjectionApplyResult.APPLIED, setOf(fixture.resultId))
            assertThat(status(fixture.resultId)).isEqualTo(expectedStatus)
        }
    }

    @Test
    fun `이미 공개된 실행의 상태 보강과 낙찰 대기는 완료 ID를 반환하지 않는다`() {
        val opened = fixture("OPENED-ENRICH", FINAL_AWARD)
        assertOutcome(port.apply(finalAward(opened, VERSION)), BidNoticeResultProjectionApplyResult.APPLIED, emptySet())

        val pending = fixture("AWARD-PENDING", FINAL_AWARD)
        jdbc.update("UPDATE bid_notice_results SET result_status = 'AWARD_PENDING' WHERE id = ?", pending.resultId)
        assertOutcome(port.apply(finalAward(pending, VERSION)), BidNoticeResultProjectionApplyResult.APPLIED, emptySet())

        val noRows = fixture("NO-ROWS-COMPLETION", FINAL_AWARD)
        val noRowsCommand =
            BidNoticeResultScalarNoRowsCommand(
                noRows.payloadId,
                noRows.targetId,
                FINAL_AWARD,
                VERSION,
                NOW,
                FP_A,
                listOf(noRows.resultId),
            )
        assertOutcome(port.applyNoRows(noRowsCommand), BidNoticeResultProjectionApplyResult.APPLIED, emptySet())
        assertThat(status(noRows.resultId)).isEqualTo("AWARD_PENDING")
    }

    @Test
    fun `재입찰은 기존 미공개 실행만 완료 ID로 반환하고 새 실행은 제외한다`() {
        val fixture = fixture("REBID-FIRST", REBID)
        jdbc.update("UPDATE bid_notice_results SET result_status = 'NOT_PUBLISHED' WHERE id = ?", fixture.resultId)
        val nextKey = BidNoticeResultExecutionKey(fixture.noticeId, "1", "002")

        val outcome =
            port.apply(
                BidNoticeResultScalarProjectionCommand.Rebid(
                    fixture.payloadId,
                    fixture.targetId,
                    REBID,
                    VERSION,
                    NOW,
                    FP_A,
                    nextKey,
                    fixture.resultId,
                    NOW.plusDays(1),
                    NOW.plusDays(2),
                    "재입찰",
                ),
            )

        assertOutcome(outcome, BidNoticeResultProjectionApplyResult.APPLIED, setOf(fixture.resultId))
        assertThat(status(fixture.resultId)).isEqualTo("REBID")
        assertThat(status(activeResultId(nextKey))).isEqualTo("NOT_PUBLISHED")
    }

    @Test
    fun `분류번호와 재입찰번호가 다르면 각각 독립된 완료 ID를 반환한다`() {
        val fixture = fixture("INDEPENDENT")
        jdbc.update("DELETE FROM bid_notice_results WHERE id = ?", fixture.resultId)
        val keys =
            listOf(
                fixture.key,
                fixture.key.copy(bidClassificationNo = "2"),
                fixture.key.copy(rebidNo = "002"),
            )

        val completed =
            keys.mapIndexed { index, key ->
                port
                    .apply(opening(fixture.copy(key = key), VERSION.plusSeconds(index.toLong()), ("c$index").padEnd(64, 'c'), "공개"))
                    .completedResultIds
                    .single()
            }

        assertThat(completed).doesNotHaveDuplicates().hasSize(3)
    }

    private fun publicCommand(
        fixture: Fixture,
        status: String,
        version: OffsetDateTime,
    ): BidNoticeResultScalarProjectionCommand =
        when (status) {
            "OPENED" -> opening(fixture, version, FP_A, "개찰")
            "AWARDED" -> finalAward(fixture, version)
            "UNSUCCESSFUL" ->
                BidNoticeResultScalarProjectionCommand.Failing(
                    fixture.payloadId,
                    fixture.targetId,
                    FAILING,
                    version,
                    NOW,
                    FP_A,
                    fixture.key,
                    "유찰",
                )
            "REBID" ->
                opening(fixture, version, FP_A, "재입찰").copy(progress = NaraBidResultOpeningProgress.REBID)
            else -> error("지원하지 않는 테스트 상태입니다. status=$status")
        }

    private fun operationFor(status: String): BidNoticeResultSourceOperation =
        when (status) {
            "OPENED" -> OPENING
            "AWARDED" -> FINAL_AWARD
            "UNSUCCESSFUL" -> FAILING
            "REBID" -> OPENING
            else -> error("지원하지 않는 테스트 상태입니다. status=$status")
        }

    private fun finalAward(
        fixture: Fixture,
        version: OffsetDateTime,
    ) = BidNoticeResultScalarProjectionCommand.FinalAward(
        fixture.payloadId,
        fixture.targetId,
        FINAL_AWARD,
        version,
        NOW,
        FP_A,
        fixture.key,
        1,
        "낙찰사",
        "1234567890",
        null,
        null,
        null,
        null,
        null,
        NOW.minusHours(1),
        null,
        null,
    )

    private fun assertOutcome(
        outcome: kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultProjectionOutcome,
        expectedDecision: BidNoticeResultProjectionApplyResult,
        expectedCompletedIds: Set<Long>,
    ) {
        assertThat(outcome.decision).isEqualTo(expectedDecision)
        assertThat(outcome.completedResultIds).containsExactlyInAnyOrderElementsOf(expectedCompletedIds)
    }

    private fun activeResultId(key: BidNoticeResultExecutionKey): Long =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM bid_notice_results WHERE bid_notice_id = ? AND bid_clsfc_no = ? AND rbid_no = ? AND deleted_at IS NULL",
                Long::class.java,
                key.bidNoticeId,
                key.bidClassificationNo,
                key.rebidNo,
            ),
        )

    private fun opening(
        fixture: Fixture,
        version: OffsetDateTime,
        fingerprint: String,
        notice: String?,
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

    private fun setInputAt(
        payloadId: Long,
        inputAt: String,
        container: (String) -> String = { "[$it]" },
    ) {
        val items = container("""{"inptDt": "$inputAt"}""")
        jdbc.update(
            "UPDATE bid_notice_result_source_payloads SET payload_json = ?::jsonb WHERE id = ?",
            """{"response": {"body": {"items": $items}}}""",
            payloadId,
        )
    }

    /** 같은 공고의 개찰 요약을 [fetchedAt]에 다시 받은 원문을 만든다. */
    private fun summaryPayload(
        fixture: Fixture,
        fetchedAt: OffsetDateTime,
    ): Long {
        val suffix = System.nanoTime()
        // 같은 수집 실행 안에서는 페이지 번호가 겹칠 수 없어 다음 번호를 쓴다.
        val pageNo =
            id(
                """
                SELECT max(page_no) + 1 FROM bid_notice_result_source_payloads
                WHERE collection_run_id = (SELECT collection_run_id FROM bid_notice_result_source_payloads WHERE id = ?)
                """.trimIndent(),
                fixture.payloadId,
            )
        val jobId =
            id(
                """
                INSERT INTO nara_source_payload_processing_jobs
                    (payload_type, request_key, collection_run_id, collection_operation, page_no, status)
                SELECT payload_type, ?, collection_run_id, collection_operation, ?, status
                FROM nara_source_payload_processing_jobs
                WHERE id = (SELECT processing_job_id FROM bid_notice_result_source_payloads WHERE id = ?)
                RETURNING id
                """.trimIndent(),
                "JOB-AGAIN-$suffix",
                pageNo,
                fixture.payloadId,
            )
        return id(
            """
            INSERT INTO bid_notice_result_source_payloads
                (processing_job_id, request_key, source, source_operation, request_scope, business_type,
                 request_params, payload_json, fetched_at, collection_run_id, collection_operation, page_no, item_count)
            SELECT ?, ?, source, source_operation, request_scope, business_type,
                   request_params, payload_json, ?, collection_run_id, collection_operation, ?, item_count
            FROM bid_notice_result_source_payloads
            WHERE id = ?
            RETURNING id
            """.trimIndent(),
            jobId,
            "PAYLOAD-AGAIN-$suffix",
            fetchedAt,
            pageNo,
            fixture.payloadId,
        )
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
