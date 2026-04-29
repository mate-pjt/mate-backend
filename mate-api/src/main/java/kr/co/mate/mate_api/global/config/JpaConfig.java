package kr.co.mate.mate_api.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * JPA Auditing 설정.
 * <p>
 * dateTimeProvider를 통해 Clock Bean을 사용하여
 * {@code @CreatedDate}, {@code @LastModifiedDate}가 항상 Asia/Seoul 기준으로 동작합니다.
 * 테스트에서는 Clock.fixed()를 주입하여 시간을 제어할 수 있습니다.
 */
@Configuration
@EnableJpaAuditing(dateTimeProviderRef = "dateTimeProvider")
public class JpaConfig {

    @Bean
    public DateTimeProvider dateTimeProvider(Clock clock) {
        return () -> Optional.of(LocalDateTime.now(clock));
    }
}
