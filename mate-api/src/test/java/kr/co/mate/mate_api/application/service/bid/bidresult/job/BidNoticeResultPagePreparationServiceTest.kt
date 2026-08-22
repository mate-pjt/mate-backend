package kr.co.mate.mate_api.application.service.bid.bidresult.job

import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSemanticGroup
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultTargetBinding
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.BidNoticeResultSourceVersionSelector
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.FailingNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.FinalAwardNormalizer
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeParser
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultEnvelopeStatus
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultFieldReader
import kr.co.mate.mate_api.application.service.bid.bidresult.parser.NaraBidResultItemContainerReader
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
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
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
            NaraBidResultEnvelopeParser(NaraBidResultItemContainerReader()),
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
        assertThat(result.itemFailures.single().bidClassificationNo).isEqualTo("1")
        assertThat(result.itemFailures.single().rebidNo).isEqualTo("001")
    }

    @Test
    @DisplayName("실패 identity는 exact key만 읽고 유효한 분류와 3자리 회차만 보존한다")
    fun prepare_failureIdentity_usesExactValidatedKeysOnly() {
        val invalidRound = participantItem().replace("\"rbidNo\":\"001\"", "\"rbidNo\":\"01\"").replace("1,234,567.89", "-1")
        val aliasOnly =
            participantItem()
                .replace("\"bidClsfcNo\":\"1\"", "\"bidClassificationNo\":\"1\"")
                .replace("1,234,567.89", "-1")

        val classOnly =
            prepare(resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT), invalidRound)
                as BidNoticeResultPagePreparationResult.Page
        val unidentified =
            prepare(resultContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT), aliasOnly)
                as BidNoticeResultPagePreparationResult.Page

        assertThat(classOnly.itemFailures.single().bidClassificationNo).isEqualTo("1")
        assertThat(classOnly.itemFailures.single().rebidNo).isNull()
        assertThat(unidentified.itemFailures.single().bidClassificationNo).isNull()
        assertThat(unidentified.itemFailures.single().rebidNo).isNull()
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
        assertThat(item.candidate?.sequenceNo).isEqualTo(1)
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
    @DisplayName("선택형 후보 필드가 모두 비어 있으면 예비가격 공통값만 정규화한다")
    fun prepare_reservePriceMetadataOnly_returnsNormalizedItemWithoutCandidate() {
        val result =
            prepare(
                noticeContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL),
                reserveMetadataOnlyItem(),
            ) as BidNoticeResultPagePreparationResult.Page
        val item = (result.items as BidNoticeResultPreparedItems.ReservePrices).values.single()

        assertThat(item.plannedPrice).isEqualByComparingTo("44216598")
        assertThat(item.declaredReservePriceCount).isEqualTo(1)
        assertThat(item.candidate).isNull()
    }

    @Test
    @DisplayName("복수예가순번과 기초예정가격 중 하나만 있으면 item failure다")
    fun prepare_reservePriceIncompleteCandidatePair_returnsInvalidFieldPair() {
        val result =
            prepare(
                noticeContext(BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL),
                """{${key()},"totRsrvtnPrceNum":"1","compnoRsrvtnPrceSno":"1","bsisPlnprc":"","drwtYn":"N","inptDt":"2026-08-12 12:30:00"}""",
            ) as BidNoticeResultPagePreparationResult.Page

        assertThat(result.itemFailures.single().errorCode).isEqualTo(NaraBidResultParseErrorCode.INVALID_FIELD_PAIR)
        assertThat(result.itemFailures.single().errorField).isEqualTo("compnoRsrvtnPrceSno")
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

    @ParameterizedTest(name = "{0} -> {2}")
    @CsvSource(
        "GET_OPENG_RESULT_LIST_INFO_THNG, GOODS, OPENING_SUMMARY",
        "GET_OPENG_RESULT_LIST_INFO_CNSTWK, CONSTRUCTION, OPENING_SUMMARY",
        "GET_OPENG_RESULT_LIST_INFO_SERVC, SERVICE, OPENING_SUMMARY",
        "GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT, CONSTRUCTION, PARTICIPANT",
        "GET_SCSBID_LIST_STTUS_THNG, GOODS, FINAL_AWARD",
        "GET_SCSBID_LIST_STTUS_CNSTWK, CONSTRUCTION, FINAL_AWARD",
        "GET_SCSBID_LIST_STTUS_SERVC, SERVICE, FINAL_AWARD",
        "GET_OPENG_RESULT_LIST_INFO_FAILING, CONSTRUCTION, FAILING",
        "GET_OPENG_RESULT_LIST_INFO_REBID, CONSTRUCTION, REBID",
        "GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL, GOODS, RESERVE_PRICE",
        "GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL, CONSTRUCTION, RESERVE_PRICE",
        "GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL, SERVICE, RESERVE_PRICE",
    )
    @DisplayName("12개 BID_RESULT operation은 공식 배열에서 각 semantic subtype으로 dispatch된다")
    fun prepare_directArray_dispatchesEverySourceOperation(
        operation: BidNoticeResultSourceOperation,
        businessType: BidType,
        expectedGroup: BidNoticeResultSemanticGroup,
    ) {
        val result =
            prepare(operationContext(operation, businessType, expectedGroup), itemFor(expectedGroup))
                as BidNoticeResultPagePreparationResult.Page

        assertThat(result.sourceOperation).isEqualTo(operation)
        assertThat(operation.semanticGroup).isEqualTo(expectedGroup)
        assertThat(result.observation.envelopeStatus).isEqualTo(NaraBidResultEnvelopeStatus.HAS_ROWS)
        assertThat(result.observation.totalCount).isEqualTo(1)
        assertThat(result.observation.succeededItemCount).isEqualTo(1)
        assertThat(result.observation.failedItemCount).isZero()
        assertThat(result.itemFailures).isEmpty()
        when (expectedGroup) {
            BidNoticeResultSemanticGroup.OPENING_SUMMARY ->
                assertThat(result.items).isInstanceOf(BidNoticeResultPreparedItems.OpeningSummaries::class.java)
            BidNoticeResultSemanticGroup.PARTICIPANT ->
                assertThat(result.items).isInstanceOf(BidNoticeResultPreparedItems.Participants::class.java)
            BidNoticeResultSemanticGroup.FINAL_AWARD ->
                assertThat(result.items).isInstanceOf(BidNoticeResultPreparedItems.FinalAwards::class.java)
            BidNoticeResultSemanticGroup.FAILING ->
                assertThat(result.items).isInstanceOf(BidNoticeResultPreparedItems.Failures::class.java)
            BidNoticeResultSemanticGroup.REBID ->
                assertThat(result.items).isInstanceOf(BidNoticeResultPreparedItems.Rebids::class.java)
            BidNoticeResultSemanticGroup.RESERVE_PRICE ->
                assertThat(result.items).isInstanceOf(BidNoticeResultPreparedItems.ReservePrices::class.java)
        }
    }

    @Test
    @DisplayName("공식 배열의 비객체 item은 원문 index와 JSON을 유지해 실패로 격리한다")
    fun prepare_directArrayWithNonObject_preservesFailureEvidence() {
        val result =
            prepare(summaryContext(), "[\"invalid\",${openingItem()}]", total = 2)
                as BidNoticeResultPagePreparationResult.Page

        val failure = result.itemFailures.single()
        val success = (result.items as BidNoticeResultPreparedItems.OpeningSummaries).values.single()
        assertThat(result.observation.succeededItemCount).isEqualTo(1)
        assertThat(result.observation.failedItemCount).isEqualTo(1)
        assertThat(failure.itemIndex).isZero()
        assertThat(failure.rawItemJson.stringValue()).isEqualTo("invalid")
        assertThat(success.itemIndex).isEqualTo(1)
        assertThat(success.rawItemJson).isEqualTo(jsonMapper.readTree(openingItem()))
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
    ): BidNoticeResultPagePreparationResult {
        val parsed = jsonMapper.readTree(itemJson)
        val items = if (parsed.isArray) parsed else jsonMapper.createArrayNode().add(parsed)
        return service.prepare(context, payload(items, total))
    }

    private fun payload(
        items: JsonNode,
        total: Int,
    ): JsonNode =
        jsonMapper.readTree(
            """{"response":{"header":{"resultCode":"00","resultMsg":"OK"},"body":{"pageNo":1,"numOfRows":100,"totalCount":$total,"items":$items}}}""",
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

    private fun operationContext(
        operation: BidNoticeResultSourceOperation,
        businessType: BidType,
        expectedGroup: BidNoticeResultSemanticGroup,
    ): BidNoticeResultPagePreparationContext {
        val scope =
            if (expectedGroup == BidNoticeResultSemanticGroup.OPENING_SUMMARY) {
                BidNoticeResultRequestScope.WINDOW
            } else {
                BidNoticeResultRequestScope.BID_NOTICE
            }
        val resultBinding =
            expectedGroup in
                setOf(
                    BidNoticeResultSemanticGroup.PARTICIPANT,
                    BidNoticeResultSemanticGroup.FAILING,
                    BidNoticeResultSemanticGroup.REBID,
                )
        assertThat(operation.targetBinding == BidNoticeResultTargetBinding.RESULT).isEqualTo(resultBinding)
        return BidNoticeResultPagePreparationContext(
            sourcePayloadId = 1,
            sourceOperation = operation,
            businessType = businessType,
            requestScope = scope,
            requestedPageNo = 1,
            requestedNumOfRows = 100,
            fetchedAt = fetchedAt,
            requestedBidNoticeNo = "R26BK00000001".takeIf { scope == BidNoticeResultRequestScope.BID_NOTICE },
            requestedBidNoticeOrder = "000".takeIf { scope == BidNoticeResultRequestScope.BID_NOTICE },
            requestedBidClassificationNo = "1".takeIf { resultBinding },
            requestedRebidNo = "001".takeIf { resultBinding },
        )
    }

    private fun itemFor(group: BidNoticeResultSemanticGroup): String =
        when (group) {
            BidNoticeResultSemanticGroup.OPENING_SUMMARY -> openingItem()
            BidNoticeResultSemanticGroup.PARTICIPANT -> participantItem()
            BidNoticeResultSemanticGroup.FINAL_AWARD -> awardItem()
            BidNoticeResultSemanticGroup.FAILING -> failingItem()
            BidNoticeResultSemanticGroup.REBID -> rebidItem("002")
            BidNoticeResultSemanticGroup.RESERVE_PRICE -> reserveItem(1, 1)
        }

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

    private fun reserveMetadataOnlyItem() =
        """{${key()},"plnprc":"44216598","totRsrvtnPrceNum":"1","compnoRsrvtnPrceSno":"","bsisPlnprc":"","drwtYn":"N","inptDt":"2026-08-12 12:30:00"}"""
}
