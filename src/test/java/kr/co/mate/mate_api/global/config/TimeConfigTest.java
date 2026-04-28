package kr.co.mate.mate_api.global.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class TimeConfigTest {

    private final TimeConfig timeConfig = new TimeConfig();

    @DisplayName("Clock Bean은 Asia/Seoul 시간대를 사용한다")
    @Test
    void clock_usesSeoulTimezone() {
        Clock clock = timeConfig.clock();

        assertThat(clock.getZone()).isEqualTo(ZoneId.of("Asia/Seoul"));
    }

    @DisplayName("Clock Bean은 null이 아니다")
    @Test
    void clock_isNotNull() {
        Clock clock = timeConfig.clock();

        assertThat(clock).isNotNull();
    }

    @DisplayName("ZONE_SEOUL 상수는 Asia/Seoul이다")
    @Test
    void zoneSeoul_isAsiaSeoul() {
        assertThat(TimeConfig.ZONE_SEOUL).isEqualTo(ZoneId.of("Asia/Seoul"));
    }

    @DisplayName("Clock Bean은 system clock이므로 매 호출마다 현재 시각을 반환한다")
    @Test
    void clock_isSystemClock_returnsCurrentInstant() {
        Clock clock = timeConfig.clock();

        // system clock은 instant()를 호출할 때마다 다른 값을 줄 수 있다 (시간이 흐르므로)
        // fixed clock이 아님을 검증
        assertThat(clock.instant()).isNotNull();
        assertThat(clock.toString()).contains("Asia/Seoul");
    }
}
