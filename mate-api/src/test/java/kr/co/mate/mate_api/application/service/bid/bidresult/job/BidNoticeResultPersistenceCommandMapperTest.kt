package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.port.out.bid.bidresult.command.BidNoticeResultScalarProjectionCommand
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultLockedTarget
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultParentNotice
import kr.co.mate.mate_api.application.port.out.bid.bidresult.result.BidNoticeResultSourcePayloadRecord
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetStage
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.BidNoticeResultSourceKey
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFailingItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFinalAwardItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemFailure
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultNormalizedItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningSummaryItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParseErrorCode
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParticipantItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultRebidItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultReservePriceCandidate
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultReservePriceItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

class BidNoticeResultPersistenceCommandMapperTest {
    private val mapper = BidNoticeResultPersistenceCommandMapper(BidNoticeResultContentFingerprint())
    private val json = JsonMapper.builder().build().readTree("{}")

    @Test
    fun `여섯 semantic item을 scalar와 whole-set command로 매핑한다`() {
        val scenarios =
            listOf(
                scenario(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK, opening()),
                scenario(BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK, award()),
                scenario(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_FAILING, failing()),
                scenario(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID, rebid()),
                scenario(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT, participant()),
                scenario(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL, reserve()),
            )

        val resolved =
            scenarios.map { (operation, item) ->
                mapper.map(
                    source(operation),
                    page(operation, item),
                    target(operation),
                    parents(),
                    NOW,
                )
            }

        assertThat(resolved.take(4).map { it.scalarProjections.size }).containsOnly(1)
        assertThat(resolved[4].evidence.participantRows).hasSize(1)
        assertThat(resolved[5].evidence.reserveRows).hasSize(1)
        assertThat(resolved).allSatisfy {
            assertThat(it.succeededItemCount).isEqualTo(1)
            assertThat(it.failedItemCount).isZero()
            assertThat(it.evidence.observation.reportedTotalCount).isEqualTo(1)
        }
    }

    @Test
    fun `한 분류에 낙찰자가 여러 곳이면 응답 순서와 관계없이 한 결과로 묶는다`() {
        val operation = BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK
        val cheapest = award().copy(winnerName = "가장 싼 업체", winnerBusinessNo = "1111111111", successfulBidAmount = BigDecimal("660"))
        val next =
            award().copy(
                itemIndex = 1,
                winnerName = "다음 업체",
                winnerBusinessNo = "2222222222",
                successfulBidAmount = BigDecimal("870"),
            )

        fun resolve(vararg items: NaraBidResultFinalAwardItem) =
            mapper.map(
                source(operation),
                page(operation, award()).copy(items = BidNoticeResultPreparedItems.FinalAwards(items.toList())),
                target(operation),
                parents(),
                NOW,
            )

        val resolved = resolve(next, cheapest)
        val command = resolved.scalarProjections.single() as BidNoticeResultScalarProjectionCommand.FinalAward

        assertThat(resolved.succeededItemCount).isEqualTo(2)
        assertThat(command.winnerName).isEqualTo("가장 싼 업체")
        assertThat(resolved.otherWinners.getValue(command).map { it.name }).containsExactly("다음 업체")
        assertThat(resolve(cheapest, next).scalarProjections).containsExactly(command)
        assertThat(resolve(cheapest).scalarProjections.single().contentFingerprint).isNotEqualTo(command.contentFingerprint)
    }

    @Test
    fun `낙찰자가 한 곳이면 이미 저장된 fingerprint와 같은 값을 만든다`() {
        val item = award()
        val values =
            listOf(
                "FINAL_AWARD",
                listOf(20L, item.key.bidClassificationNo, item.key.rebidNo),
                item.participantCount,
                item.winnerName,
                item.winnerBusinessNo,
                item.winnerCeoName,
                item.winnerAddress,
                item.winnerPhone,
                item.successfulBidAmount,
                item.successfulBidRate,
                item.openedAt,
                item.successfulBidDate,
                item.successfulBidOfficer,
            )
        val operation = BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK

        val command = mapper.map(source(operation), page(operation, item), target(operation), parents(), NOW).scalarProjections.single()

        assertThat(command.contentFingerprint).isEqualTo(BidNoticeResultContentFingerprint().create(values))
    }

    @Test
    fun `부모 공고 없음과 업무 유형 불일치는 item 실패로 격리한다`() {
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
        val prepared = page(operation, opening())

        val missing = mapper.map(source(operation), prepared, target(operation), emptyMap(), NOW)
        val mismatch =
            mapper.map(
                source(operation),
                prepared,
                target(operation),
                mapOf(noticeKey() to parent().copy(businessType = BidType.GOODS)),
                NOW,
            )

        assertThat(missing.succeededItemCount).isZero()
        assertThat(
            missing.evidence.failures
                .single()
                .errorCode,
        ).isEqualTo("BID_NOTICE_NOT_FOUND")
        assertThat(
            mismatch.evidence.failures
                .single()
                .errorCode,
        ).isEqualTo("BID_NOTICE_BUSINESS_TYPE_MISMATCH")
        assertThat(
            missing.evidence.failures
                .single()
                .bidClassificationNo,
        ).isEqualTo("1")
        assertThat(
            missing.evidence.failures
                .single()
                .rebidNo,
        ).isEqualTo("001")
    }

    @Test
    fun `WINDOW target 없는 실패는 parent lookup으로 exact 공고와 분류 회차에 귀속한다`() {
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
        val failure = failure("1", "001")
        val prepared = failurePage(operation, failure)

        assertThat(mapper.noticeKeys(prepared)).containsExactly(noticeKey())

        val mapped = mapper.map(source(operation), prepared, null, parents(), NOW)
        val command = mapped.evidence.failures.single()

        assertThat(command.targetId).isNull()
        assertThat(command.bidNoticeId).isEqualTo(20)
        assertThat(command.bidResultId).isNull()
        assertThat(command.bidClassificationNo).isEqualTo("1")
        assertThat(command.rebidNo).isEqualTo("001")
    }

    @Test
    fun `BID_NOTICE result target과 모순된 실패 identity는 분류와 회차를 귀속하지 않는다`() {
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
        val failure =
            failure("2", "002")
        val prepared = failurePage(operation, failure)

        val mapped = mapper.map(source(operation), prepared, target(operation), parents(), NOW)

        assertThat(
            mapped.evidence.failures
                .single()
                .targetId,
        ).isEqualTo(10)
        assertThat(
            mapped.evidence.failures
                .single()
                .bidNoticeId,
        ).isEqualTo(20)
        assertThat(
            mapped.evidence.failures
                .single()
                .bidResultId,
        ).isEqualTo(30)
        assertThat(
            mapped.evidence.failures
                .single()
                .bidClassificationNo,
        ).isNull()
        assertThat(
            mapped.evidence.failures
                .single()
                .rebidNo,
        ).isNull()
    }

    @Test
    fun `실패 공고 key가 target 공고와 다르면 target과 owner identity를 모두 비운다`() {
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT
        val prepared =
            failurePage(
                operation,
                failure("1", "001").copy(bidNoticeNo = "R26BK99999999"),
            )

        val command =
            mapper
                .map(source(operation), prepared, target(operation), emptyMap(), NOW)
                .evidence.failures
                .single()

        assertThat(command.targetId).isNull()
        assertThat(command.bidNoticeId).isNull()
        assertThat(command.bidResultId).isNull()
        assertThat(command.bidClassificationNo).isNull()
        assertThat(command.rebidNo).isNull()
    }

    @Test
    fun `target 없는 실패의 parent 업무 유형이 source와 다르면 owner identity를 비운다`() {
        val operation = BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK
        val prepared = failurePage(operation, failure("1", "001"))
        val mismatchedParents = mapOf(noticeKey() to parent().copy(businessType = BidType.GOODS))

        val command =
            mapper
                .map(source(operation), prepared, null, mismatchedParents, NOW)
                .evidence.failures
                .single()

        assertThat(command.targetId).isNull()
        assertThat(command.bidNoticeId).isNull()
        assertThat(command.bidResultId).isNull()
        assertThat(command.bidClassificationNo).isNull()
        assertThat(command.rebidNo).isNull()
    }

    private fun failure(
        bidClassificationNo: String,
        rebidNo: String,
    ) = NaraBidResultItemFailure(
        itemIndex = 0,
        bidNoticeNo = NOTICE_NO,
        bidNoticeOrder = NOTICE_ORDER,
        sourceItemKey = "$NOTICE_NO:$NOTICE_ORDER:$bidClassificationNo:$rebidNo",
        bidClassificationNo = bidClassificationNo,
        rebidNo = rebidNo,
        errorCode = NaraBidResultParseErrorCode.INVALID_NUMBER,
        errorField = "bidprcAmt",
        errorMessage = "invalid",
        rawItemJson = json,
    )

    private fun failurePage(
        operation: BidNoticeResultSourceOperation,
        failure: NaraBidResultItemFailure,
    ) = BidNoticeResultPagePreparationResult.Page(
        sourcePayloadId = 1,
        sourceOperation = operation,
        requestedTargetKey = null,
        observation =
            BidNoticeResultPreparedPageObservation(
                NaraBidResultEnvelopeStatus.HAS_ROWS,
                1,
                100,
                1,
                0,
                1,
                0,
            ),
        items = BidNoticeResultPreparedItems.OpeningSummaries(emptyList()),
        itemFailures = listOf(failure),
    )

    private fun opening() = NaraBidResultOpeningSummaryItem(0, key(), NOW, NOW, 2, "1위 업체", NaraBidResultOpeningProgress.OPENED, "완료", json)

    private fun award() =
        NaraBidResultFinalAwardItem(
            0,
            key(),
            NOW,
            2,
            "낙찰업체",
            "1234567890",
            "대표",
            "주소",
            "전화",
            BigDecimal("1000"),
            BigDecimal("99.1"),
            NOW,
            LocalDate.parse("2026-08-12"),
            "담당자",
            json,
        )

    private fun failing() = NaraBidResultFailingItem(0, key(), NOW, "무응찰", json)

    private fun rebid() = NaraBidResultRebidItem(0, key(), NOW, NOW.plusDays(1), NOW.plusDays(1).plusHours(1), "재입찰", null, json)

    private fun participant() =
        NaraBidResultParticipantItem(
            0,
            key(),
            NOW,
            "1",
            "1234567890",
            "참여업체",
            "대표",
            BigDecimal("900"),
            BigDecimal("90"),
            "정상",
            1,
            2,
            NOW,
            null,
            null,
            null,
            null,
            json,
        )

    private fun reserve() =
        NaraBidResultReservePriceItem(
            0,
            key(),
            NOW,
            BigDecimal("1100"),
            BigDecimal("1000"),
            15,
            NaraBidResultReservePriceCandidate(1, BigDecimal("990")),
            true,
            2,
            "기준",
            NOW,
            3,
            NOW,
            BigDecimal("800"),
            json,
        )

    private fun page(
        operation: BidNoticeResultSourceOperation,
        item: NaraBidResultNormalizedItem,
    ) = BidNoticeResultPagePreparationResult.Page(
        1,
        operation,
        null,
        BidNoticeResultPreparedPageObservation(NaraBidResultEnvelopeStatus.HAS_ROWS, 1, 100, 1, 1, 0, 0),
        when (item) {
            is NaraBidResultOpeningSummaryItem -> BidNoticeResultPreparedItems.OpeningSummaries(listOf(item))
            is NaraBidResultFinalAwardItem -> BidNoticeResultPreparedItems.FinalAwards(listOf(item))
            is NaraBidResultFailingItem -> BidNoticeResultPreparedItems.Failures(listOf(item))
            is NaraBidResultRebidItem -> BidNoticeResultPreparedItems.Rebids(listOf(item))
            is NaraBidResultParticipantItem -> BidNoticeResultPreparedItems.Participants(listOf(item))
            is NaraBidResultReservePriceItem -> BidNoticeResultPreparedItems.ReservePrices(listOf(item))
        },
        emptyList(),
    )

    private fun source(operation: BidNoticeResultSourceOperation) =
        BidNoticeResultSourcePayloadRecord(
            1,
            1,
            "request",
            operation,
            if (operation.targetStage ==
                BidNoticeResultTargetStage.SUMMARY
            ) {
                BidNoticeResultRequestScope.WINDOW
            } else {
                BidNoticeResultRequestScope.BID_NOTICE
            },
            BidType.CONSTRUCTION,
            json,
            json,
            NOW,
            1,
            1,
            if (operation.targetStage == BidNoticeResultTargetStage.DETAIL) 10 else null,
            1,
            1,
        )

    private fun target(operation: BidNoticeResultSourceOperation) =
        BidNoticeResultLockedTarget(
            10,
            1,
            operation.targetStage,
            operation,
            20,
            NOTICE_NO,
            NOTICE_ORDER,
            30,
            "1",
            "001",
            BidType.CONSTRUCTION,
            "direct",
            1,
            "PENDING",
        )

    private fun parents() = mapOf(noticeKey() to parent())

    private fun parent() = BidNoticeResultParentNotice(20, NOTICE_NO, NOTICE_ORDER, BidType.CONSTRUCTION)

    private fun noticeKey() =
        kr.co.mate.mate_api.application.port.out.bid.bidresult.model
            .BidNoticeResultNoticeKey(NOTICE_NO, NOTICE_ORDER)

    private fun key() = BidNoticeResultSourceKey(NOTICE_NO, NOTICE_ORDER, "1", "001")

    private fun scenario(
        operation: BidNoticeResultSourceOperation,
        item: NaraBidResultNormalizedItem,
    ) = operation to item

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        const val NOTICE_NO = "R26BK00000001"
        const val NOTICE_ORDER = "000"
    }
}
