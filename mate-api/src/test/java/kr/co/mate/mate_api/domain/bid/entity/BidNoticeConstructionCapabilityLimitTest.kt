package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class BidNoticeConstructionCapabilityLimitTest {
    private val current = IndustryReferenceTarget(1L, "4989", "지반조성ㆍ포장공사업")

    @Test
    @DisplayName("CURRENT_CODE는 원문 코드와 current master 코드가 정확히 같아야 한다")
    fun currentCode_mismatchedCode_rejects() {
        assertThatThrownBy {
            limit(
                rawName = current.name,
                rawCode = "4991",
                status = BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_CODE,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    @DisplayName("CURRENT_NAME은 제한된 정규화 뒤에도 current master 이름과 다르면 거부한다")
    fun currentName_mismatchedName_rejects() {
        assertThatThrownBy {
            limit(
                rawName = "금속창호ㆍ지붕건축물조립공사업",
                rawCode = "legacy",
                status = BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_NAME,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    @DisplayName("CURRENT_NAME은 separator와 공백 표기 차이를 같은 current 이름으로 허용한다")
    fun currentName_separatorDifference_accepts() {
        val limit =
            limit(
                rawName = "지반조성 · 포장공사업",
                rawCode = "legacy",
                status = BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_NAME,
            )

        assertThat(limit.hasValidCurrentSourceRelation()).isTrue()
    }

    private fun limit(
        rawName: String,
        rawCode: String,
        status: BidNoticeConstructionCapabilityLimitMappingStatus,
    ) = BidNoticeConstructionCapabilityLimit(
        groupNo = 1,
        sequenceNo = 1,
        rawEntry = "[1^$rawName^$rawCode^100]",
        rawIndustryName = rawName,
        rawIndustryCode = rawCode,
        requiredAmountKrw = BigDecimal("100"),
        mappingStatus = status,
        matchedIndustry = current,
        industryReferenceMappingId = null,
    )
}
