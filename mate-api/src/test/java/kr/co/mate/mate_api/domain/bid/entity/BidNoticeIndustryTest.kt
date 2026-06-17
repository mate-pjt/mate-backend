package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.company.entity.Industry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class BidNoticeIndustryTest {
    @Nested
    @DisplayName("생성")
    inner class Create {
        @DisplayName("isMain을 생략하면 false로 생성된다")
        @Test
        fun isMainOmitted_defaultsToFalse() {
            val bidNotice = createBidNotice()
            val industry = Industry(name = "토목")

            val bidNoticeIndustry =
                BidNoticeIndustry(
                    bidNotice = bidNotice,
                    industry = industry,
                )

            assertThat(bidNoticeIndustry.bidNotice).isEqualTo(bidNotice)
            assertThat(bidNoticeIndustry.industry).isEqualTo(industry)
            assertThat(bidNoticeIndustry.isMain).isFalse()
            assertThat(bidNoticeIndustry.id).isNull()
        }

        @DisplayName("isMain을 true로 명시하면 true로 생성된다")
        @Test
        fun isMainExplicitTrue_preserved() {
            val bidNotice = createBidNotice()
            val industry = Industry(name = "건축")

            val bidNoticeIndustry =
                BidNoticeIndustry(
                    bidNotice = bidNotice,
                    industry = industry,
                    isMain = true,
                )

            assertThat(bidNoticeIndustry.bidNotice).isEqualTo(bidNotice)
            assertThat(bidNoticeIndustry.industry).isEqualTo(industry)
            assertThat(bidNoticeIndustry.isMain).isTrue()
            assertThat(bidNoticeIndustry.id).isNull()
        }
    }

    private fun createBidNotice(): BidNotice =
        BidNotice(
            bidNtceNo = "202605190001",
            bidNtceOrd = "00",
            noticeName = "테스트 공고",
        )
}
