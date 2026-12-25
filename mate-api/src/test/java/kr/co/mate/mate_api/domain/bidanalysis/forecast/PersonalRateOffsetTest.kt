package kr.co.mate.mate_api.domain.bidanalysis.forecast

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.within
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class PersonalRateOffsetTest {
    @Test
    fun `같은 업체가 같은 공고를 다시 물으면 폭이 같고, 업체나 공고가 바뀌면 달라진다`() {
        val offset = PersonalRateOffset.of("company-1", bidNoticeId = 7)

        assertThat(PersonalRateOffset.of("company-1", bidNoticeId = 7)).isEqualTo(offset)
        assertThat(PersonalRateOffset.of("company-2", bidNoticeId = 7)).isNotEqualTo(offset)
        assertThat(PersonalRateOffset.of("company-1", bidNoticeId = 8)).isNotEqualTo(offset)
    }

    @Test
    fun `폭은 한 칸을 벗어나지 않고 업체 사이에 고르게 퍼진다`() {
        val offsets = (1..20_000).map { PersonalRateOffset.of("company-$it", bidNoticeId = 7) }

        assertThat(offsets.min()).isEqualTo(BigDecimal("-0.0200"))
        assertThat(offsets.max()).isEqualTo(BigDecimal("0.0200"))
        assertThat(offsets.toSet()).hasSize(401)
        assertThat(offsets.map { it.toDouble() }.average()).isCloseTo(0.0, within(0.0005))
    }
}
