package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.RegionalMandatoryJointContractRule
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.OffsetDateTime

class NaraBidNoticeUpsertCommandMapperTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    @DisplayName("source payload parsed item의 raw JSON을 입찰공고 upsert command로 변환한다")
    fun toCommand_parsedItem_mapsRawItemJson() {
        val parsedItem =
            NaraBidNoticeListParsedItem(
                itemIndex = 0,
                bidNtceNo = "20260623-002",
                bidNtceOrd = "03",
                bidType = BidType.CONSTRUCTION,
                sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
                noticeName = "원본 payload 공고",
                noticePublishedAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
                qualificationRegistrationDeadlineAt = null,
                contractMethod = ContractMethod.GENERAL,
                successfulBidMethod = null,
                lowerBoundRate = BigDecimal("87.745"),
                amountMetadata =
                    BidNoticeAmountMetadata(
                        budgetAmount = Money.wons(150_000L),
                        estimatedPrice = Money.wons(120_000L),
                    ),
                jointSupplyMetadata =
                    BidNoticeJointSupplyMetadata(
                        regionalMandatoryRule = RegionalMandatoryJointContractRule.APPLICABLE,
                    ),
                status = BidNoticeStatus.NORMAL,
                noticeChangedAt = null,
                changeReason = null,
                sourceItemKey = "20260623-002:03",
                rawItemJson =
                    rawItemJson(
                        """
                        {
                          "bidNtceNo": "20260623-002",
                          "bidNtceOrd": "03",
                          "bidNtceNm": "원본 payload 공고",
                          "bidMethdNm": "전자입찰",
                          "bidBeginDt": "2026-06-23 09:00:00",
                          "bidClseDt": "2026-06-24 18:00:00",
                          "opengDt": "2026-06-25 10:30:00",
                          "ntceInsttNm": "원본 공고기관",
                          "dminsttNm": "원본 수요기관",
                          "asignBdgtAmt": "150000",
                          "presmptPrce": 120000,
                          "bidPrtcptLmtYn": "Y",
                          "rgnDutyJntcontrctYn": "Y",
                          "cnstrtsiteRgnNm": "경상남도 밀양시",
                          "pqEvalYn": "Y",
                          "dtlsBidYn": "Y"
                        }
                        """.trimIndent(),
                    ),
            )

        val command = parsedItem.toUpsertCommand()

        assertThat(command.bidNtceNo).isEqualTo("20260623-002")
        assertThat(command.bidNtceOrd).isEqualTo("03")
        assertThat(command.key.bidNtceNo).isEqualTo("20260623-002")
        assertThat(command.key.bidNtceOrd).isEqualTo("03")
        assertThat(command.noticeName).isEqualTo("원본 payload 공고")
        assertThat(command.bidBeginDate).isEqualTo(LocalDateTime.of(2026, 6, 23, 9, 0))
        assertThat(command.bidEndDate).isEqualTo(LocalDateTime.of(2026, 6, 24, 18, 0))
        assertThat(command.openDate).isEqualTo(LocalDateTime.of(2026, 6, 25, 10, 30))
        assertThat(command.orderAgencyName).isEqualTo("원본 공고기관")
        assertThat(command.demandAgencyName).isEqualTo("원본 수요기관")
        assertThat(command.orderingRegionName).isEqualTo("경상남도 밀양시")
        assertThat(command.amountMetadata.budgetAmount?.longValue()).isEqualTo(150_000L)
        assertThat(command.amountMetadata.estimatedPrice?.longValue()).isEqualTo(120_000L)
        assertThat(command.lowerBoundRate).isEqualByComparingTo(BigDecimal("87.745"))
        assertThat(command.jointSupplyMetadata.regionalMandatoryRule).isEqualTo(RegionalMandatoryJointContractRule.APPLICABLE)
        assertThat(command.isPqRequired).isTrue()
        assertThat(command.isDetailedBid).isTrue()
        assertThat(command.bidMethod).isEqualTo("전자입찰")
    }

    @Test
    @DisplayName("nullable 필드는 source payload mapper 기본값으로 변환한다")
    fun toCommand_nullFields_usesDefaults() {
        val notice = parsedItem("20260623-003", "00", "기본값 공고")
        val command = notice.toUpsertCommand()

        assertThat(command.noticeName).isEqualTo("기본값 공고")
        assertThat(command.bidBeginDate).isNull()
        assertThat(command.bidEndDate).isNull()
        assertThat(command.openDate).isNull()
        assertThat(command.orderAgencyName).isEqualTo("")
        assertThat(command.demandAgencyName).isEqualTo("")
        assertThat(command.orderingRegionName).isNull()
        assertThat(command.amountMetadata.budgetAmount).isNull()
        assertThat(command.amountMetadata.estimatedPrice).isNull()
        assertThat(command.isPqRequired).isFalse()
        assertThat(command.isDetailedBid).isFalse()
        assertThat(command.bidMethod).isEqualTo("")
    }

    @ParameterizedTest
    @EnumSource(BidType::class)
    @DisplayName("검산된 parsed item 업무 유형은 하드코딩 없이 저장 command에 전달한다")
    fun toCommand_allBidTypes_preservesParsedBidType(bidType: BidType) {
        val command = parsedItem("20260623-TYPE", "00", "업무 유형 공고", bidType).toUpsertCommand()

        assertThat(command.bidType).isEqualTo(bidType)
    }

    @Test
    @DisplayName("검산된 상태·변경 시각·원문 사유를 저장 command에 그대로 전달한다")
    fun toCommand_changeMetadata_preservesNormalizedValues() {
        val changedAt = OffsetDateTime.parse("2026-08-11T14:30:00+09:00")
        val command =
            parsedItem(
                bidNtceNo = "20260623-CHANGE",
                bidNtceOrd = "00",
                noticeName = "변경공고",
                status = BidNoticeStatus.MODIFIED,
                noticeChangedAt = changedAt,
                changeReason = "  원문 사유  ",
            ).toUpsertCommand()

        assertThat(command.status).isEqualTo(BidNoticeStatus.MODIFIED)
        assertThat(command.noticeChangedAt).isEqualTo(changedAt)
        assertThat(command.changeReason).isEqualTo("  원문 사유  ")
    }

    @Test
    @DisplayName("검증된 재공고 이력 값을 저장 command에 그대로 전달한다")
    fun toCommand_reannouncementMetadata_preservesNormalizedValues() {
        val command =
            parsedItem(
                bidNtceNo = "20260623-RE",
                bidNtceOrd = "00",
                noticeName = "재공고",
                isReannouncement = true,
                previousBidNoticeNo = "20260623-ORIGINAL",
            ).toUpsertCommand()

        assertThat(command.isReannouncement).isTrue()
        assertThat(command.previousBidNoticeNo).isEqualTo("20260623-ORIGINAL")
    }

    @Test
    @DisplayName("여러 parsed item을 같은 순서의 upsert command 목록으로 변환한다")
    fun toCommands_parsedItems_preservesOrder() {
        val first = parsedItem(bidNtceNo = "A", bidNtceOrd = "00", noticeName = "첫 번째")
        val second = parsedItem(bidNtceNo = "B", bidNtceOrd = "01", noticeName = "두 번째")

        val commands = listOf(first, second).toUpsertCommands()

        assertThat(commands).hasSize(2)
        assertThat(commands[0].bidNtceNo).isEqualTo("A")
        assertThat(commands[0].noticeName).isEqualTo("첫 번째")
        assertThat(commands[1].bidNtceNo).isEqualTo("B")
        assertThat(commands[1].noticeName).isEqualTo("두 번째")
    }

    @Test
    @DisplayName("같은 bidNtceNo라도 bidNtceOrd가 다르면 다른 command key를 만든다")
    fun toCommands_sameBidNoticeNoDifferentOrder_createsDifferentKeys() {
        val first = parsedItem(bidNtceNo = "20260623-001", bidNtceOrd = "00", noticeName = "원공고")
        val second = parsedItem(bidNtceNo = "20260623-001", bidNtceOrd = "01", noticeName = "정정공고")

        val commands = listOf(first, second).toUpsertCommands()

        assertThat(commands[0].key).isNotEqualTo(commands[1].key)
        assertThat(commands[0].key.bidNtceNo).isEqualTo("20260623-001")
        assertThat(commands[0].key.bidNtceOrd).isEqualTo("00")
        assertThat(commands[1].key.bidNtceNo).isEqualTo("20260623-001")
        assertThat(commands[1].key.bidNtceOrd).isEqualTo("01")
    }

    @Test
    @DisplayName("raw JSON의 key와 parsed item key가 달라도 parsed item key를 command key로 사용한다")
    fun toCommand_parsedItemKeyDiffersFromRawJson_usesParsedItemKey() {
        val parsedItem =
            NaraBidNoticeListParsedItem(
                itemIndex = 0,
                bidNtceNo = "PARSED",
                bidNtceOrd = "01",
                bidType = BidType.CONSTRUCTION,
                sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
                noticeName = "원본 payload 공고",
                noticePublishedAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
                qualificationRegistrationDeadlineAt = null,
                contractMethod = ContractMethod.GENERAL,
                successfulBidMethod = null,
                status = BidNoticeStatus.NORMAL,
                noticeChangedAt = null,
                changeReason = null,
                sourceItemKey = "PARSED:01",
                rawItemJson =
                    rawItemJson(
                        """
                        {
                          "bidNtceNo": "RAW",
                          "bidNtceOrd": "99",
                          "bidNtceNm": "원본 payload 공고"
                        }
                        """.trimIndent(),
                    ),
            )

        val command = parsedItem.toUpsertCommand()

        assertThat(command.bidNtceNo).isEqualTo("PARSED")
        assertThat(command.bidNtceOrd).isEqualTo("01")
        assertThat(command.key.bidNtceNo).isEqualTo("PARSED")
        assertThat(command.key.bidNtceOrd).isEqualTo("01")
        assertThat(command.noticeName).isEqualTo("원본 payload 공고")
    }

    @Test
    @DisplayName("parsed item의 blank date와 missing amount는 null/0원 기본값으로 변환한다")
    fun toCommand_parsedItemBlankDateAndMissingAmount_usesDefaults() {
        val parsedItem =
            NaraBidNoticeListParsedItem(
                itemIndex = 0,
                bidNtceNo = "20260623-005",
                bidNtceOrd = "00",
                bidType = BidType.CONSTRUCTION,
                sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
                noticeName = "기본값 공고",
                noticePublishedAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
                qualificationRegistrationDeadlineAt = null,
                contractMethod = ContractMethod.GENERAL,
                successfulBidMethod = null,
                status = BidNoticeStatus.NORMAL,
                noticeChangedAt = null,
                changeReason = null,
                sourceItemKey = "20260623-005:00",
                rawItemJson =
                    rawItemJson(
                        """
                        {
                          "bidNtceNm": "기본값 공고",
                          "bidBeginDt": " "
                        }
                        """.trimIndent(),
                    ),
            )

        val command = parsedItem.toUpsertCommand()

        assertThat(command.bidBeginDate).isNull()
        assertThat(command.amountMetadata.budgetAmount).isNull()
        assertThat(command.amountMetadata.estimatedPrice).isNull()
    }

    private fun parsedItem(
        bidNtceNo: String,
        bidNtceOrd: String,
        noticeName: String,
        bidType: BidType = BidType.CONSTRUCTION,
        status: BidNoticeStatus = BidNoticeStatus.NORMAL,
        noticeChangedAt: OffsetDateTime? = null,
        changeReason: String? = null,
        isReannouncement: Boolean = false,
        previousBidNoticeNo: String? = null,
    ): NaraBidNoticeListParsedItem =
        NaraBidNoticeListParsedItem(
            itemIndex = 0,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bidType = bidType,
            sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
            noticeName = noticeName,
            noticePublishedAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
            qualificationRegistrationDeadlineAt = null,
            contractMethod = ContractMethod.GENERAL,
            successfulBidMethod = null,
            status = status,
            noticeChangedAt = noticeChangedAt,
            changeReason = changeReason,
            isReannouncement = isReannouncement,
            previousBidNoticeNo = previousBidNoticeNo,
            sourceItemKey = "$bidNtceNo:$bidNtceOrd",
            rawItemJson =
                rawItemJson(
                    """
                    {
                      "bidNtceNo": "$bidNtceNo",
                      "bidNtceOrd": "$bidNtceOrd",
                      "bidNtceNm": "$noticeName"
                    }
                    """.trimIndent(),
                ),
        )

    private fun rawItemJson(json: String): JsonNode = jsonMapper.readTree(json)
}
