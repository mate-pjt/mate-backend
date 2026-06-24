package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.wons
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDateTime

class BidNoticeTest {
    @Nested
    @DisplayName("수정")
    inner class Update {
        @DisplayName("변경 가능한 공고 정보를 전달받은 값으로 갱신한다")
        @Test
        fun update_success() {
            val original =
                BidNotice(
                    bidNtceNo = "202606220001",
                    bidNtceOrd = "00",
                    noticeName = "기존 공고",
                    bidBeginDate = LocalDateTime.of(2026, 6, 1, 9, 0),
                    bidEndDate = LocalDateTime.of(2026, 6, 7, 18, 0),
                    openDate = LocalDateTime.of(2026, 6, 8, 10, 0),
                    orderAgencyName = "기존 발주기관",
                    demandAgencyName = "기존 수요기관",
                    orderingRegionName = "서울특별시",
                    budgetAmount = 10_000_000.wons,
                    estimatedPrice = 9_000_000.wons,
                    basePrice = 8_000_000.wons,
                    contractMethod = ContractMethod.GENERAL,
                    successfulBidMethod = "적격심사",
                    lowerBoundRate = BigDecimal("87.745"),
                    bidMethod = "전자입찰",
                    jointVentureMethod = "공동이행",
                    noticeUrl = "https://example.com/original",
                )
            val updated =
                BidNotice(
                    bidNtceNo = "202606229999",
                    bidNtceOrd = "01",
                    noticeName = "변경 공고",
                    bidType = BidType.SERVICE,
                    status = BidNoticeStatus.MODIFIED,
                    bidBeginDate = LocalDateTime.of(2026, 6, 10, 9, 0),
                    bidEndDate = LocalDateTime.of(2026, 6, 17, 18, 0),
                    openDate = LocalDateTime.of(2026, 6, 18, 10, 0),
                    orderAgencyName = "변경 발주기관",
                    demandAgencyName = "변경 수요기관",
                    orderingRegionName = "부산광역시",
                    budgetAmount = 20_000_000.wons,
                    estimatedPrice = 19_000_000.wons,
                    basePrice = 18_000_000.wons,
                    contractMethod = ContractMethod.LIMITED,
                    successfulBidMethod = "최저가",
                    lowerBoundRate = BigDecimal("86.500"),
                    isHasAValue = true,
                    pureConstructionCost = 17_000_000.wons,
                    isLocalRestricted = true,
                    isIndustryRestricted = true,
                    isSiteExplanationRequired = true,
                    isJointVentureMandatory = true,
                    isPqRequired = true,
                    isPerformanceRecordRequired = true,
                    isCrossMarketAllowed = true,
                    isDetailedBid = true,
                    bidMethod = "직찰",
                    jointVentureMethod = "분담이행",
                    noticeUrl = "https://example.com/updated",
                )

            original.update(updated)

            assertThat(original.bidNtceNo).isEqualTo("202606220001")
            assertThat(original.bidNtceOrd).isEqualTo("01")
            assertThat(original.noticeName).isEqualTo("변경 공고")
            assertThat(original.bidType).isEqualTo(BidType.SERVICE)
            assertThat(original.status).isEqualTo(BidNoticeStatus.MODIFIED)
            assertThat(original.bidBeginDate).isEqualTo(LocalDateTime.of(2026, 6, 10, 9, 0))
            assertThat(original.bidEndDate).isEqualTo(LocalDateTime.of(2026, 6, 17, 18, 0))
            assertThat(original.openDate).isEqualTo(LocalDateTime.of(2026, 6, 18, 10, 0))
            assertThat(original.orderAgencyName).isEqualTo("변경 발주기관")
            assertThat(original.demandAgencyName).isEqualTo("변경 수요기관")
            assertThat(original.orderingRegionName).isEqualTo("부산광역시")
            assertThat(original.budgetAmount).isEqualTo(20_000_000.wons)
            assertThat(original.estimatedPrice).isEqualTo(19_000_000.wons)
            assertThat(original.basePrice).isEqualTo(18_000_000.wons)
            assertThat(original.contractMethod).isEqualTo(ContractMethod.LIMITED)
            assertThat(original.successfulBidMethod).isEqualTo("최저가")
            assertThat(original.lowerBoundRate).isEqualByComparingTo(BigDecimal("86.500"))
            assertThat(original.isHasAValue).isTrue()
            assertThat(original.pureConstructionCost).isEqualTo(17_000_000.wons)
            assertThat(original.isLocalRestricted).isTrue()
            assertThat(original.isIndustryRestricted).isTrue()
            assertThat(original.isSiteExplanationRequired).isTrue()
            assertThat(original.isJointVentureMandatory).isTrue()
            assertThat(original.isPqRequired).isTrue()
            assertThat(original.isPerformanceRecordRequired).isTrue()
            assertThat(original.isCrossMarketAllowed).isTrue()
            assertThat(original.isDetailedBid).isTrue()
            assertThat(original.bidMethod).isEqualTo("직찰")
            assertThat(original.jointVentureMethod).isEqualTo("분담이행")
            assertThat(original.noticeUrl).isEqualTo("https://example.com/updated")
        }
    }

    @Nested
    @DisplayName("보호된 변경자")
    inner class ProtectedSetter {
        @DisplayName("JVM 보호 setter는 공개 API 없이 필드 값을 변경한다")
        @Test
        fun protectedSetters_success() {
            val bidNotice =
                BidNotice(
                    bidNtceNo = "202606220001",
                    bidNtceOrd = "00",
                    noticeName = "기존 공고",
                )
            val beginDate = LocalDateTime.of(2026, 7, 1, 9, 0)
            val endDate = LocalDateTime.of(2026, 7, 7, 18, 0)
            val openDate = LocalDateTime.of(2026, 7, 8, 10, 0)

            setProtectedProperty(bidNotice, "setBidNtceOrd", String::class.java, "02")
            setProtectedProperty(bidNotice, "setNoticeName", String::class.java, "보호 변경 공고")
            setProtectedProperty(bidNotice, "setBidType", BidType::class.java, BidType.GOODS)
            setProtectedProperty(bidNotice, "setStatus", BidNoticeStatus::class.java, BidNoticeStatus.CANCELLED)
            setProtectedProperty(bidNotice, "setBidBeginDate", LocalDateTime::class.java, beginDate)
            setProtectedProperty(bidNotice, "setBidEndDate", LocalDateTime::class.java, endDate)
            setProtectedProperty(bidNotice, "setOpenDate", LocalDateTime::class.java, openDate)
            setProtectedProperty(bidNotice, "setOrderAgencyName", String::class.java, "보호 발주기관")

            assertThat(bidNotice.bidNtceOrd).isEqualTo("02")
            assertThat(bidNotice.noticeName).isEqualTo("보호 변경 공고")
            assertThat(bidNotice.bidType).isEqualTo(BidType.GOODS)
            assertThat(bidNotice.status).isEqualTo(BidNoticeStatus.CANCELLED)
            assertThat(bidNotice.bidBeginDate).isEqualTo(beginDate)
            assertThat(bidNotice.bidEndDate).isEqualTo(endDate)
            assertThat(bidNotice.openDate).isEqualTo(openDate)
            assertThat(bidNotice.orderAgencyName).isEqualTo("보호 발주기관")
        }
    }

    private fun setProtectedProperty(
        bidNotice: BidNotice,
        methodName: String,
        parameterType: Class<*>,
        value: Any,
    ) {
        val setter = BidNotice::class.java.getDeclaredMethod(methodName, parameterType)
        setter.isAccessible = true
        setter.invoke(bidNotice, value)
    }
}
