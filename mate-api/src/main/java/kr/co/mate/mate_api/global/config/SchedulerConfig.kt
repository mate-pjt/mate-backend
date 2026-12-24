package kr.co.mate.mate_api.global.config

import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import javax.sql.DataSource

@Configuration
@ConditionalOnProperty(prefix = "mate.runtime", name = ["scheduling-enabled"], havingValue = "true", matchIfMissing = false)
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "15m")
class SchedulerConfig {
    @Bean
    fun lockProvider(dataSource: DataSource): JdbcTemplateLockProvider =
        JdbcTemplateLockProvider(
            JdbcTemplateLockProvider.Configuration
                .builder()
                .withJdbcTemplate(JdbcTemplate(dataSource))
                // 여러 서버의 JVM 시간이 조금 달라도 PostgreSQL 시간을 기준으로 lock 만료를 판단한다.
                .usingDbTime()
                .build(),
        )

    /**
     * 예약 작업만 쓰는 스레드 풀이다.
     * 이 bean이 없으면 Spring이 WebSocket broker의 스케줄러(CPU 수만큼, 운영 2개)를 골라, 외부 응답을 기다리는 작업 둘이
     * 나머지 예약 작업을 모두 멈춘다. 이름이 `taskScheduler`여야 여러 스케줄러 중 이것이 선택된다.
     */
    @Bean
    fun taskScheduler(): ThreadPoolTaskScheduler =
        ThreadPoolTaskScheduler().apply {
            poolSize = SCHEDULED_TASK_THREADS
            setThreadNamePrefix("mate-scheduled-")
        }

    private companion object {
        /** 외부 기관·저장소·메일을 호출하는 예약 작업(약 10개)이 동시에 기다려도 나머지가 돌 수 있는 크기다. */
        const val SCHEDULED_TASK_THREADS = 12
    }
}
