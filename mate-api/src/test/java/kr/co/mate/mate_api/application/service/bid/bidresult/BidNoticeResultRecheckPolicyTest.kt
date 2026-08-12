package kr.co.mate.mate_api.application.service.bid.bidresult

import kr.co.mate.mate_api.global.config.properties.BidNoticeResultRecheckProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.time.OffsetDateTime

class BidNoticeResultRecheckPolicyTest {
    private val properties = BidNoticeResultRecheckProperties()
    private val policy = BidNoticeResultRecheckPolicy(properties)
    private val base = OffsetDateTime.parse("2026-08-12T10:00:00+09:00")

    @Test
    @DisplayName("최초 slot 전에는 최초 slot을 예약한다")
    fun initialOpeningSchedule_beforeFirstSlot_returnsFirstSlot() {
        val result = policy.initialOpeningSchedule(base, base.plusMinutes(9))

        assertThat(result).isEqualTo(BidNoticeResultRecheckSchedule.Active(base.plusMinutes(10)))
    }

    @Test
    @DisplayName("최초 slot 정각에는 해당 고정 slot을 예약한다")
    fun initialOpeningSchedule_atFirstSlot_returnsSameSlot() {
        val result = policy.initialOpeningSchedule(base, base.plusMinutes(10))

        assertThat(result).isEqualTo(BidNoticeResultRecheckSchedule.Active(base.plusMinutes(10)))
    }

    @Test
    @DisplayName("최초 일정 생성이 지연되면 현재 시각 이전의 가장 최근 고정 slot을 선택한다")
    fun initialOpeningSchedule_betweenSlots_returnsLatestDueSlot() {
        val result = policy.initialOpeningSchedule(base, base.plusMinutes(25))

        assertThat(result).isEqualTo(BidNoticeResultRecheckSchedule.Active(base.plusMinutes(20)))
    }

    @Test
    @DisplayName("다음 개찰 확인은 현재 시각보다 엄격히 뒤인 slot을 선택한다")
    fun nextOpeningSchedule_atSlot_returnsFollowingSlot() {
        val result = policy.nextOpeningSchedule(base, base.plusMinutes(10))

        assertThat(result).isEqualTo(BidNoticeResultRecheckSchedule.Active(base.plusMinutes(20)))
    }

    @Test
    @DisplayName("개찰 재확인 기한 뒤에는 EXHAUSTED다")
    fun nextOpeningSchedule_afterLastSlot_returnsExhausted() {
        val result = policy.nextOpeningSchedule(base, base.plus(properties.openingDailyUntil))

        assertThat(result).isEqualTo(BidNoticeResultRecheckSchedule.Exhausted)
    }

    @Test
    @DisplayName("최종 낙찰 확인도 기준시각에 고정된 다음 slot을 선택한다")
    fun nextAwardSchedule_atFirstSlot_returnsSecondSlot() {
        val current = base.plus(properties.awardInitialDelay)

        val result = policy.nextAwardSchedule(base, current)

        assertThat(result).isEqualTo(BidNoticeResultRecheckSchedule.Active(current.plus(properties.awardInterval)))
    }

    @Test
    @DisplayName("최종 낙찰 확인 기한에는 이후 slot이 없어 EXHAUSTED다")
    fun nextAwardSchedule_atExhaustBoundary_returnsExhausted() {
        val result = policy.nextAwardSchedule(base, base.plus(properties.awardExhaustAfter))

        assertThat(result).isEqualTo(BidNoticeResultRecheckSchedule.Exhausted)
    }

    @Test
    @DisplayName("0 이하 duration 설정은 생성 시 거부한다")
    fun properties_zeroDuration_throwsIllegalArgumentException() {
        assertThrows<IllegalArgumentException> {
            BidNoticeResultRecheckProperties(openingFastInterval = Duration.ZERO)
        }
    }

    @Test
    @DisplayName("재확인 구간 순서가 뒤집히면 생성 시 거부한다")
    fun properties_invalidRangeOrder_throwsIllegalArgumentException() {
        assertThrows<IllegalArgumentException> {
            BidNoticeResultRecheckProperties(openingFastUntil = Duration.ofDays(4))
        }
    }
}
