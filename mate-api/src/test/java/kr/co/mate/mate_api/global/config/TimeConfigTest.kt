package kr.co.mate.mate_api.global.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.ZoneId

class TimeConfigTest {
    private val timeConfig = TimeConfig()

    @DisplayName("Clock Bean은 Asia/Seoul 시간대를 사용한다")
    @Test
    fun clock_usesSeoulTimezone() {
        val clock = timeConfig.clock()

        assertThat(clock.zone).isEqualTo(ZoneId.of("Asia/Seoul"))
    }

    @DisplayName("Clock Bean은 null이 아니다")
    @Test
    fun clock_isNotNull() {
        val clock = timeConfig.clock()

        assertThat(clock).isNotNull()
    }

    @DisplayName("ZONE_SEOUL 상수는 Asia/Seoul이다")
    @Test
    fun zoneSeoul_isAsiaSeoul() {
        assertThat(TimeConfig.ZONE_SEOUL).isEqualTo(ZoneId.of("Asia/Seoul"))
    }

    @DisplayName("Clock Bean은 system clock이므로 매 호출마다 현재 시각을 반환한다")
    @Test
    fun clock_isSystemClock_returnsCurrentInstant() {
        val clock = timeConfig.clock()

        assertThat(clock.instant()).isNotNull()
        assertThat(clock.toString()).contains("Asia/Seoul")
    }
}
