package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.out.nara.NaraBidNotice
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeListParsedItem
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime
import java.time.OffsetDateTime

class NaraBidNoticeUpsertCommandMapperTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Test
    @DisplayName("나라장터 port model을 입찰공고 upsert command로 변환한다")
    fun toCommand_naraBidNotice_mapsPersistedFields() {
        val notice =
            naraBidNotice(
                bidNtceNo = "20260623-001",
                bidNtceOrd = "02",
                bidNtceNm = "공사 공고",
                bidMethdNm = "전자입찰",
                bidBeginDt = "2026-06-23 09:00:00",
                bidClseDt = "2026-06-24 18:00:00",
                opengDt = "2026-06-25 10:30:00",
                ntceInsttNm = "공고기관",
                dminsttNm = "수요기관",
                asignBdgtAmt = 100_000L,
                presmptPrce = 90_000L,
                bidPrtcptLmtYn = "Y",
                rgnDutyJntcontrctYn = "Y",
                pqEvalYn = "Y",
                dtlsBidYn = "Y",
            )

        val command = notice.toUpsertCommand()

        assertThat(command.bidNtceNo).isEqualTo("20260623-001")
        assertThat(command.bidNtceOrd).isEqualTo("02")
        assertThat(command.key.bidNtceNo).isEqualTo("20260623-001")
        assertThat(command.key.bidNtceOrd).isEqualTo("02")
        assertThat(command.noticeName).isEqualTo("공사 공고")
        assertThat(command.bidType).isEqualTo(BidType.CONSTRUCTION)
        assertThat(command.status).isEqualTo(BidNoticeStatus.NORMAL)
        assertThat(command.bidBeginDate).isEqualTo(LocalDateTime.of(2026, 6, 23, 9, 0))
        assertThat(command.bidEndDate).isEqualTo(LocalDateTime.of(2026, 6, 24, 18, 0))
        assertThat(command.openDate).isEqualTo(LocalDateTime.of(2026, 6, 25, 10, 30))
        assertThat(command.orderAgencyName).isEqualTo("공고기관")
        assertThat(command.demandAgencyName).isEqualTo("수요기관")
        assertThat(command.orderingRegionName).isEqualTo("기타(API 추가조회 필요)")
        assertThat(command.budgetAmount?.longValue()).isEqualTo(100_000L)
        assertThat(command.estimatedPrice?.longValue()).isEqualTo(90_000L)
        assertThat(command.isLocalRestricted).isTrue()
        assertThat(command.isJointVentureMandatory).isTrue()
        assertThat(command.isPqRequired).isTrue()
        assertThat(command.isDetailedBid).isTrue()
        assertThat(command.bidMethod).isEqualTo("전자입찰")
    }

    @Test
    @DisplayName("source payload parsed item의 raw JSON을 입찰공고 upsert command로 변환한다")
    fun toCommand_parsedItem_mapsRawItemJson() {
        val parsedItem =
            NaraBidNoticeListParsedItem(
                itemIndex = 0,
                bidNtceNo = "20260623-002",
                bidNtceOrd = "03",
                sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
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
        assertThat(command.budgetAmount?.longValue()).isEqualTo(150_000L)
        assertThat(command.estimatedPrice?.longValue()).isEqualTo(120_000L)
        assertThat(command.isLocalRestricted).isTrue()
        assertThat(command.isJointVentureMandatory).isTrue()
        assertThat(command.isPqRequired).isTrue()
        assertThat(command.isDetailedBid).isTrue()
        assertThat(command.bidMethod).isEqualTo("전자입찰")
    }

    @Test
    @DisplayName("nullable 필드는 기존 직접 수집 경로와 같은 기본값으로 변환한다")
    fun toCommand_nullFields_usesDefaults() {
        val notice =
            naraBidNotice(
                bidNtceNo = "20260623-003",
                bidNtceOrd = "00",
                bidNtceNm = "기본값 공고",
            )
        val command = notice.toUpsertCommand()

        assertThat(command.noticeName).isEqualTo("기본값 공고")
        assertThat(command.bidBeginDate).isNull()
        assertThat(command.bidEndDate).isNull()
        assertThat(command.openDate).isNull()
        assertThat(command.orderAgencyName).isEqualTo("")
        assertThat(command.demandAgencyName).isEqualTo("")
        assertThat(command.orderingRegionName).isNull()
        assertThat(command.budgetAmount?.longValue()).isEqualTo(0L)
        assertThat(command.estimatedPrice?.longValue()).isEqualTo(0L)
        assertThat(command.isLocalRestricted).isFalse()
        assertThat(command.isJointVentureMandatory).isFalse()
        assertThat(command.isPqRequired).isFalse()
        assertThat(command.isDetailedBid).isFalse()
        assertThat(command.bidMethod).isEqualTo("")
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
                sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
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
    @DisplayName("direct Nara port model의 invalid date는 null로 변환한다")
    fun toCommand_naraBidNoticeInvalidDate_mapsInvalidOrBlankDateToNull() {
        val notice =
            naraBidNotice(
                bidNtceNo = "20260623-004",
                bidNtceOrd = "00",
                bidNtceNm = "날짜 경계 공고",
                bidBeginDt = "bad-date",
                bidClseDt = "2026-06-24 18:00:00",
                opengDt = " ",
            )

        val command = notice.toUpsertCommand()

        assertThat(command.bidBeginDate).isNull()
        assertThat(command.bidEndDate).isEqualTo(LocalDateTime.of(2026, 6, 24, 18, 0))
        assertThat(command.openDate).isNull()
    }

    @Test
    @DisplayName("parsed item의 blank date와 missing amount는 null/0원 기본값으로 변환한다")
    fun toCommand_parsedItemBlankDateAndMissingAmount_usesDefaults() {
        val parsedItem =
            NaraBidNoticeListParsedItem(
                itemIndex = 0,
                bidNtceNo = "20260623-005",
                bidNtceOrd = "00",
                sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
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
        assertThat(command.budgetAmount?.longValue()).isEqualTo(0L)
        assertThat(command.estimatedPrice?.longValue()).isEqualTo(0L)
    }

    @Test
    @DisplayName("Y가 아닌 flag 값은 모두 false로 변환한다")
    fun toCommand_nonYesFlags_mapToFalse() {
        val notice =
            naraBidNotice(
                bidNtceNo = "20260623-006",
                bidNtceOrd = "00",
                bidNtceNm = "flag 경계 공고",
                bidPrtcptLmtYn = "N",
                pqEvalYn = "y",
                dtlsBidYn = " ",
            )

        val command = notice.toUpsertCommand()

        assertThat(command.isLocalRestricted).isFalse()
        assertThat(command.isPqRequired).isFalse()
        assertThat(command.isDetailedBid).isFalse()
    }

    private fun parsedItem(
        bidNtceNo: String,
        bidNtceOrd: String,
        noticeName: String,
    ): NaraBidNoticeListParsedItem =
        NaraBidNoticeListParsedItem(
            itemIndex = 0,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            sourceVersionAt = OffsetDateTime.parse("2026-06-23T08:00:00+09:00"),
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

    private fun naraBidNotice(
        bidNtceNo: String,
        bidNtceOrd: String,
        bidNtceNm: String,
        bidMethdNm: String? = null,
        bidBeginDt: String? = null,
        bidClseDt: String? = null,
        opengDt: String? = null,
        ntceInsttNm: String? = null,
        dminsttNm: String? = null,
        asignBdgtAmt: Long? = null,
        presmptPrce: Long? = null,
        bidPrtcptLmtYn: String? = null,
        rgnDutyJntcontrctYn: String? = null,
        pqEvalYn: String? = null,
        dtlsBidYn: String? = null,
    ): NaraBidNotice =
        NaraBidNotice(
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            bidNtceNm = bidNtceNm,
            chgDt = "2026-06-23 08:00:00",
            rgstDt = "2026-06-23 07:00:00",
            ntceKindNm = null,
            bidMethdNm = bidMethdNm,
            cntrctCnclsMthdNm = null,
            bidBeginDt = bidBeginDt,
            bidClseDt = bidClseDt,
            opengDt = opengDt,
            ntceInsttNm = ntceInsttNm,
            dminsttNm = dminsttNm,
            asignBdgtAmt = asignBdgtAmt,
            presmptPrce = presmptPrce,
            sucsfbidLwltRate = null,
            bidPrtcptLmtYn = bidPrtcptLmtYn,
            ntceDscrptYn = null,
            rgnDutyJntcontrctYn = rgnDutyJntcontrctYn,
            pqEvalYn = pqEvalYn,
            arsltCmptYn = null,
            mtltyAdvcPsblYn = null,
            dtlsBidYn = dtlsBidYn,
            cmmnSpldmdMethdCd = null,
            ntceSpecDocUrl1 = null,
            ntceSpecFileNm1 = null,
        )
}
