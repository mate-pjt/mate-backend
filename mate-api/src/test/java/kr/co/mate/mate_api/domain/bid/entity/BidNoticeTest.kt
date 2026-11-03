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
import java.time.OffsetDateTime

class BidNoticeTest {
    @Test
    @DisplayName("최신 공고로 교체할 때 등급과 원문을 함께 바꾸고 무등급이면 이전 등급을 제거한다")
    fun update_contractDetails_replacesAndClearsGrade() {
        val notice = BidNotice("GRADE-001", "00", "등급 검증 공고")
        notice.update(
            BidNotice(
                "GRADE-001",
                "00",
                "등급 검증 공고",
                contractMethod = ContractMethod.LIMITED,
                sourceVersionAt = OffsetDateTime.parse("2026-10-27T00:00:00Z"),
                contractMethodDetailSnapshot =
                    ContractMethodDetailSnapshot(
                        OffsetDateTime.parse("2026-10-27T00:00:00Z"),
                        1L,
                        ContractMethod.LIMITED,
                        5,
                        " 제한경쟁(5등급) ",
                    ),
            ),
        )
        assertThat(notice.contractMethodGrade).isEqualTo(5)
        assertThat(notice.contractMethodRaw).isEqualTo(" 제한경쟁(5등급) ")

        notice.update(
            BidNotice(
                "GRADE-001",
                "00",
                "등급 검증 공고",
                contractMethod = ContractMethod.LIMITED,
                sourceVersionAt = OffsetDateTime.parse("2026-10-27T01:00:00Z"),
                contractMethodDetailSnapshot =
                    ContractMethodDetailSnapshot(
                        OffsetDateTime.parse("2026-10-27T01:00:00Z"),
                        2L,
                        ContractMethod.LIMITED,
                        null,
                        "제한경쟁",
                    ),
            ),
        )

        assertThat(notice.contractMethod).isEqualTo(ContractMethod.LIMITED)
        assertThat(notice.contractMethodGrade).isNull()
        assertThat(notice.contractMethodRaw).isEqualTo("제한경쟁")
    }

    @Test
    fun detailSnapshot_staleAndLegacy_preservesEvidenceWithoutCurrentDetails() {
        val time = OffsetDateTime.parse("2026-10-27T00:00:00Z")
        val snapshot = ContractMethodDetailSnapshot(time, 1L, ContractMethod.LIMITED, 5, " 제한경쟁(5등급) ")
        val stale =
            BidNotice(
                "TEST",
                "00",
                "synthetic",
                contractMethod = ContractMethod.GENERAL,
                sourceVersionAt = time.plusHours(1),
                contractMethodDetailSnapshot = snapshot,
            )
        assertThat(stale.contractMethodDetailStatus).isEqualTo(ContractMethodDetailStatus.STALE)
        assertThat(stale.contractMethodGrade).isNull()
        assertThat(stale.contractMethodRaw).isNull()
        assertThat(stale.contractMethodDetailSnapshot).isEqualTo(snapshot)
        val legacy = BidNotice("TEST", "00", "synthetic", contractMethodGrade = 5, contractMethodRaw = "legacy")
        assertThat(legacy.contractMethodDetailStatus).isEqualTo(ContractMethodDetailStatus.UNAVAILABLE)
        assertThat(legacy.contractMethodRaw).isNull()
        assertThat(legacy.contractMethodDetailSnapshot.raw).isEqualTo("legacy")
    }

    @Test
    fun detailSnapshot_sameDatabaseInstant_comparesOffsetAndMicrosecondRounding() {
        val time = OffsetDateTime.parse("2026-10-27T00:00:00.123456600Z")
        val snapshot = ContractMethodDetailSnapshot(time, 1L, ContractMethod.LIMITED, null, "제한경쟁")
        assertThat(snapshot.statusFor(OffsetDateTime.parse("2026-10-27T09:00:00.123457+09:00"), ContractMethod.LIMITED))
            .isEqualTo(ContractMethodDetailStatus.CURRENT)
        assertThat(snapshot.statusFor(time, ContractMethod.GENERAL)).isEqualTo(ContractMethodDetailStatus.UNAVAILABLE)
        assertThat(snapshot.statusFor(time.minusSeconds(1), ContractMethod.LIMITED)).isEqualTo(ContractMethodDetailStatus.UNAVAILABLE)
    }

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
                    amountMetadata = BidNoticeAmountMetadata(10_000_000.wons, 9_000_000.wons),
                    contractMethod = ContractMethod.GENERAL,
                    successfulBidMethod = "적격심사",
                    lowerBoundRate = BigDecimal("87.745"),
                    bidMethod = "전자입찰",
                    jointSupplyMetadata = BidNoticeJointSupplyMetadata(methodName = "공동이행"),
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
                    amountMetadata = BidNoticeAmountMetadata(20_000_000.wons, 19_000_000.wons),
                    contractMethod = ContractMethod.LIMITED,
                    successfulBidMethod = "최저가",
                    lowerBoundRate = BigDecimal("86.500"),
                    isLocalRestricted = true,
                    isIndustryRestricted = true,
                    isSiteExplanationRequired = true,
                    isPqRequired = true,
                    eligibilityMetadata =
                        BidNoticeEligibilityMetadata(
                            performanceCompetition = true,
                            manufacturingRestrictionRequired = true,
                            mutualMarketEntryAllowed = true,
                        ),
                    isDetailedBid = true,
                    bidMethod = "직찰",
                    jointSupplyMetadata = BidNoticeJointSupplyMetadata(methodName = "분담이행"),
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
            assertThat(original.amountMetadata.budgetAmount).isEqualTo(20_000_000.wons)
            assertThat(original.amountMetadata.estimatedPrice).isEqualTo(19_000_000.wons)
            assertThat(original.contractMethod).isEqualTo(ContractMethod.LIMITED)
            assertThat(original.successfulBidMethod).isEqualTo("최저가")
            assertThat(original.lowerBoundRate).isEqualByComparingTo(BigDecimal("86.500"))
            assertThat(original.isLocalRestricted).isTrue()
            assertThat(original.isIndustryRestricted).isTrue()
            assertThat(original.isSiteExplanationRequired).isTrue()
            assertThat(original.isPqRequired).isTrue()
            assertThat(original.eligibilityMetadata.performanceCompetition).isTrue()
            assertThat(original.eligibilityMetadata.mutualMarketEntryAllowed).isTrue()
            assertThat(original.isDetailedBid).isTrue()
            assertThat(original.bidMethod).isEqualTo("직찰")
            assertThat(original.jointSupplyMetadata.methodName).isEqualTo("분담이행")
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
