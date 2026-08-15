package kr.co.mate.mate_api.adapter.out.http.nara.statistics

import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsPermitPort
import kr.co.mate.mate_api.global.config.properties.PublicProcurementStatisticsProperties
import org.springframework.stereotype.Component
import java.util.concurrent.locks.LockSupport

/** 공식 30 TPS 아래의 설정값으로 한 process의 통계 요청 시작 간격을 제한한다. */
@Component
class PublicProcurementStatisticsRequestLimiter(
    properties: PublicProcurementStatisticsProperties,
) : PublicProcurementStatisticsPermitPort {
    private val lock = Any()
    private val intervalNanos = 1_000_000_000L / properties.maxRequestsPerSecond
    private var nextPermitNanos: Long = 0L

    /** DB cursor 후보가 있을 때만 bounded permit을 기다린다. */
    override fun acquire() {
        val waitNanos =
            synchronized(lock) {
                val now = System.nanoTime()
                val permitAt = maxOf(now, nextPermitNanos)
                nextPermitNanos = permitAt + intervalNanos
                permitAt - now
            }
        if (waitNanos > 0L) LockSupport.parkNanos(waitNanos)
    }
}
