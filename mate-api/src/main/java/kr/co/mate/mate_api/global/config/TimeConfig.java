package kr.co.mate.mate_api.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * 시간 관련 설정.
 * <p>
 * 운영 환경에서는 Asia/Seoul 기준 시계를 사용하며,
 * 테스트에서는 Clock.fixed()를 주입하여 시간을 제어할 수 있습니다.
 */
@Configuration
public class TimeConfig {

    public static final ZoneId ZONE_SEOUL = ZoneId.of("Asia/Seoul");

    @Bean
    public Clock clock() {
        return Clock.system(ZONE_SEOUL);
    }
}
