package kr.co.mate.mate_api.global.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.ZoneId

@Configuration
class TimeConfig {
    companion object {
        val ZONE_SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }

    @Bean
    fun clock(): Clock = Clock.system(ZONE_SEOUL)
}
