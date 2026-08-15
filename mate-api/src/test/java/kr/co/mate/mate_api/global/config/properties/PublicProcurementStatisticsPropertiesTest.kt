package kr.co.mate.mate_api.global.config.properties

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PublicProcurementStatisticsPropertiesTest {
    @Test
    fun `pagination을 포함한 요청 burst가 공식 TPS 상한을 넘으면 거부한다`() {
        assertThrows<IllegalArgumentException> {
            PublicProcurementStatisticsProperties(
                maxPages = 2,
                maxRows = 200,
                maxRequestsPerSecond = 16,
            )
        }
    }
}
