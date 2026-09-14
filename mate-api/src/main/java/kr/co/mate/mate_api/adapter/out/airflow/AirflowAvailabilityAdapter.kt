package kr.co.mate.mate_api.adapter.out.airflow

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.ManualCollectionAvailabilityPort
import kr.co.mate.mate_api.global.config.properties.AirflowProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.RuntimeFeatureErrorCode
import org.springframework.stereotype.Component

/** 서비스가 HTTP 설정을 알지 않고도 런타임의 수집 비활성 정책을 확인하게 한다. */
@Component
class AirflowAvailabilityAdapter(
    private val properties: AirflowProperties,
) : ManualCollectionAvailabilityPort {
    override fun requireAvailable() {
        if (!properties.enabled) throw MateException(RuntimeFeatureErrorCode.MANUAL_COLLECTION_DISABLED)
    }
}
