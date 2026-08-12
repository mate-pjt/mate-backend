package kr.co.mate.mate_api.application.service.bid.bidresult.job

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
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultNormalizedItem
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningSummaryItem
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
    }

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
