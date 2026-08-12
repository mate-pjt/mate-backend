package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.BidNoticeResultSourceVersionSelector
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.FailingNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.FinalAwardNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeParser
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFieldReader
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultNormalizerSupport
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultOpeningProgress
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultParseErrorCode
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.OpeningSummaryNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.ParticipantNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.RebidNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.ReservePriceNormalizer
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.OffsetDateTime

class BidNoticeResultPagePreparationServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val reader = NaraBidResultFieldReader()
    private val support = NaraBidResultNormalizerSupport(reader, BidNoticeResultSourceVersionSelector(reader))
    private val service =
        BidNoticeResultPagePreparationService(
            NaraBidResultEnvelopeParser(),
            listOf(
                OpeningSummaryNormalizer(support),
                ParticipantNormalizer(support),
                FinalAwardNormalizer(support),
                FailingNormalizer(support),
                RebidNormalizer(support),
                ReservePriceNormalizer(support),
            ),
        )
    private val fetchedAt = OffsetDateTime.parse("2026-08-12T03:00:00Z")

    @Test
    @DisplayName("개찰 요약의 상태와 공식 inptDt version을 정규화한다")
    fun prepare_openingSummary_returnsNormalizedOpeningItem() {
        val result = prepare(summaryContext(), openingItem()) as BidNoticeResultPagePreparationResult.Page
        val item = (result.items as BidNoticeResultPreparedItems.OpeningSummaries).values.single()

        assertThat(item.progress).isEqualTo(NaraBidResultOpeningProgress.OPENED)
        assertThat(item.participantCount).isEqualTo(2)
        assertThat(item.sourceVersionAt).isEqualTo(OffsetDateTime.parse("2026-08-12T11:30:00+09:00"))
        assertThat(result.observation.succeededItemCount).isEqualTo(1)
    }

    @Test
    @DisplayName("개찰 요약에 inptDt가 없으면 fetchedAt을 version으로 사용한다")
    fun prepare_openingSummaryWithoutInputAt_usesFetchedAtVersion() {
        val item = openingItem().replace(",\"inptDt\":\"2026-08-12 11:30:00\"", "")

        val result = prepare(summaryContext(), item) as BidNoticeResultPagePreparationResult.Page
        val normalized = (result.items as BidNoticeResultPreparedItems.OpeningSummaries).values.single()

        assertThat(normalized.sourceVersionAt).isEqualTo(fetchedAt)
    }

    @Test
    @DisplayName("개찰완료인데 업체 정보가 없으면 item failure로 격리한다")
    fun prepare_openedWithoutCompanyInfo_returnsItemFailure() {
        val invalid = openingItem().replace("\"opengCorpInfo\":\"1순위 업체\",", "")

        val result =
            prepare(summaryContext(), "[$invalid,${openingItem(noticeNo = "R26BK00000002")}]", total = 2)
                as BidNoticeResultPagePreparationResult.Page

        assertThat(result.observation.succeededItemCount).isEqualTo(1)
        assertThat(result.observation.failedItemCount).isEqualTo(1)
        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.MISSING_FIELD)
    }

    @Test
    @DisplayName("참여업체 숫자 필드의 쉼표를 제거하고 fetchedAt version을 사용한다")
    fun prepare_participant_returnsNormalizedParticipant() {
        val result =
            prepare(resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT), participantItem())
                as BidNoticeResultPagePreparationResult.Page
        val item = (result.items as BidNoticeResultPreparedItems.Participants).values.single()

        assertThat(item.businessNo).isEqualTo("1234567890")
        assertThat(item.bidAmount).isEqualByComparingTo(BigDecimal("1234567.89"))
        assertThat(item.sourceVersionAt).isEqualTo(fetchedAt)
    }

    @Test
    @DisplayName("참여업체의 음수 금액은 INVALID_NUMBER item failure다")
    fun prepare_participantWithNegativeAmount_returnsItemFailure() {
        val result =
            prepare(
                resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT),
                participantItem().replace("1,234,567.89", "-1"),
            )
                as BidNoticeResultPagePreparationResult.Page

        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.INVALID_NUMBER)
        assertThat(result.itemFailures.single().errorField).isEqualTo("bidprcAmt")
    }

    @Test
    @DisplayName("최종 낙찰자는 rgstDt를 필수 source version으로 사용한다")
    fun prepare_finalAward_returnsNormalizedWinner() {
        val result =
            prepare(noticeContext(BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK), awardItem())
                as BidNoticeResultPagePreparationResult.Page
        val item = (result.items as BidNoticeResultPreparedItems.FinalAwards).values.single()

        assertThat(item.winnerName).isEqualTo("낙찰업체")
        assertThat(item.sourceVersionAt).isEqualTo(OffsetDateTime.parse("2026-08-12T12:00:00+09:00"))
    }

    @Test
    @DisplayName("최종 낙찰자의 rgstDt가 없으면 item failure다")
    fun prepare_finalAwardWithoutRegisteredAt_returnsItemFailure() {
        val invalid = awardItem().replace(",\"rgstDt\":\"2026-08-12 12:00:00\"", "")

        val result =
            prepare(noticeContext(BidNoticeResultSourceOperation.GET_SCSBID_LIST_STTUS_CNSTWK), invalid)
                as BidNoticeResultPagePreparationResult.Page

        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.MISSING_FIELD)
        assertThat(result.itemFailures.single().errorField).isEqualTo("rgstDt")
    }

    @Test
    @DisplayName("유찰과 재입찰 discriminator가 operation과 다르면 item failure다")
    fun prepare_failingWithRebidDiscriminator_returnsUnexpectedOperationValue() {
        val result =
            prepare(resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_FAILING), failingItem().replace("유찰", "재입찰"))
                as BidNoticeResultPagePreparationResult.Page

        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.UNEXPECTED_OPERATION_VALUE)
    }

    @Test
    @DisplayName("재입찰 응답 회차는 요청 회차보다 커야 한다")
    fun prepare_rebidWithSameSequence_returnsInvalidRebidSequence() {
        val context = resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID, requestedRebidNo = "001")

        val result = prepare(context, rebidItem(rebidNo = "001")) as BidNoticeResultPagePreparationResult.Page

        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.INVALID_REBID_SEQUENCE)
    }

    @Test
    @DisplayName("재입찰 응답의 다음 회차와 일정을 정규화한다")
    fun prepare_rebidWithNextSequence_returnsNormalizedRebid() {
        val context = resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_REBID, requestedRebidNo = "001")

        val result = prepare(context, rebidItem(rebidNo = "002")) as BidNoticeResultPagePreparationResult.Page
        val item = (result.items as BidNoticeResultPreparedItems.Rebids).values.single()

        assertThat(item.key.rebidNo).isEqualTo("002")
        assertThat(item.bidCloseAt).isEqualTo(OffsetDateTime.parse("2026-08-13T10:00:00+09:00"))
    }

    @Test
    @DisplayName("복수예비가격 declared count 1과 sequence 1은 허용한다")
    fun prepare_reservePriceAtLowerBoundary_returnsNormalizedItem() {
        val result =
            prepare(noticeContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL), reserveItem(1, 1))
                as BidNoticeResultPagePreparationResult.Page
        val item = (result.items as BidNoticeResultPreparedItems.ReservePrices).values.single()

        assertThat(item.declaredReservePriceCount).isEqualTo(1)
        assertThat(item.sequenceNo).isEqualTo(1)
        assertThat(item.selected).isTrue()
    }

    @Test
    @DisplayName("복수예비가격 declared count 16은 item failure다")
    fun prepare_reservePriceAboveMaximum_returnsInvalidNumber() {
        val result =
            prepare(noticeContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL), reserveItem(16, 1))
                as BidNoticeResultPagePreparationResult.Page

        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.INVALID_NUMBER)
        assertThat(result.itemFailures.single().errorField).isEqualTo("totRsrvtnPrceNum")
    }

    @Test
    @DisplayName("단건 target과 다른 공고번호 item은 실패로 격리한다")
    fun prepare_directTargetMismatch_returnsUnexpectedTargetKey() {
        val result =
            prepare(
                resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT),
                participantItem(noticeNo = "OTHER"),
            )
                as BidNoticeResultPagePreparationResult.Page

        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.UNEXPECTED_TARGET_KEY)
    }

    @Test
    @DisplayName("NO_ROWS 응답은 item 없이 정상 page observation을 만든다")
    fun prepare_noRows_returnsEmptyPreparedItems() {
        val payload = jsonMapper.readTree("""{"response":{"header":{"resultCode":"03"}}}""")

        val result = service.prepare(summaryContext(), payload) as BidNoticeResultPagePreparationResult.Page

        assertThat(result.observation.totalCount).isZero()
        assertThat(result.items.size).isZero()
        assertThat(result.itemFailures).isEmpty()
    }

    private fun prepare(
        context: BidNoticeResultPagePreparationContext,
        itemJson: String,
        total: Int = 1,
    ): BidNoticeResultPagePreparationResult = service.prepare(context, payload(itemJson, total))

    private fun payload(
        itemJson: String,
        total: Int,
    ): JsonNode =
        jsonMapper.readTree(
            """{"response":{"header":{"resultCode":"00","resultMsg":"OK"},"body":{"pageNo":1,"numOfRows":100,"totalCount":$total,"items":{"item":$itemJson}}}}""",
        )

    private fun summaryContext() =
        context(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK, BidNoticeResultRequestScope.WINDOW)

    private fun noticeContext(operation: BidNoticeResultSourceOperation) = context(operation, BidNoticeResultRequestScope.BID_NOTICE)

    private fun resultContext(
        operation: BidNoticeResultSourceOperation,
        requestedRebidNo: String = "001",
    ) = context(operation, BidNoticeResultRequestScope.BID_NOTICE, "1", requestedRebidNo)

    private fun context(
        operation: BidNoticeResultSourceOperation,
        scope: BidNoticeResultRequestScope,
        classificationNo: String? = null,
        rebidNo: String? = null,
    ) = BidNoticeResultPagePreparationContext(
        1,
        operation,
        BidType.CONSTRUCTION,
        scope,
        1,
        100,
        fetchedAt,
        "R26BK00000001".takeIf { scope == BidNoticeResultRequestScope.BID_NOTICE },
        "000".takeIf { scope == BidNoticeResultRequestScope.BID_NOTICE },
        classificationNo,
        rebidNo,
    )

    private fun key(
        noticeNo: String = "R26BK00000001",
        rebidNo: String = "001",
    ) = """"bidNtceNo":"$noticeNo","bidNtceOrd":"000","bidClsfcNo":"1","rbidNo":"$rebidNo""""

    private fun openingItem(noticeNo: String = "R26BK00000001") =
        """{${key(
            noticeNo,
        )},"opengDt":"2026-08-12 11:00:00","prtcptCnum":"2","opengCorpInfo":"1순위 업체","progrsDivCdNm":"개찰완료","inptDt":"2026-08-12 11:30:00"}"""

    private fun participantItem(noticeNo: String = "R26BK00000001") =
        """{${key(
            noticeNo,
        )},"opengRsltDivNm":"개찰완료","opengRank":"1","prcbdrBizno":"1234567890","prcbdrNm":"참여업체","bidprcAmt":"1,234,567.89","bidprcrt":"87.745","bidprcDt":"2026-08-12 10:30:00"}"""

    private fun awardItem() =
        """{${key()},"bidwinnrNm":"낙찰업체","bidwinnrBizno":"1234567890","sucsfbidAmt":"1000000","fnlSucsfDate":"2026-08-12","rgstDt":"2026-08-12 12:00:00"}"""

    private fun failingItem() = """{${key()},"opengRsltDivNm":"유찰","nobidRsn":"단독응찰"}"""

    private fun rebidItem(rebidNo: String) =
        """{${key(
            rebidNo = rebidNo,
        )},"opengRsltDivNm":"재입찰","bidClseDt":"2026-08-13 10:00:00","opengDt":"2026-08-13 11:00:00","rbidRsn":"재입찰"}"""

    private fun reserveItem(
        declaredCount: Int,
        sequence: Int,
    ) =
        """{${key()},"totRsrvtnPrceNum":"$declaredCount","compnoRsrvtnPrceSno":"$sequence","bsisPlnprc":"1000000","drwtYn":"Y","inptDt":"2026-08-12 12:30:00"}"""
}
