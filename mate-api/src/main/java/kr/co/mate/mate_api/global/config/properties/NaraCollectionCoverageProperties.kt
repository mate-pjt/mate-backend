package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Instant

/** 운영 관리 시작과 유예 시간만 정의한다. 설정 자체가 자동 실행이나 사용자 권한을 활성화하지 않는다. */
@ConfigurationProperties(prefix = "mate.nara.collection-coverage")
data class NaraCollectionCoverageProperties(
    val operationalStart: Instant? = null,
    val graceSeconds: Long? = null,
) {
    init {
        require(graceSeconds == null || graceSeconds in 0..2_678_400)
        require(operationalStart == null || (operationalStart.nano == 0 && operationalStart.epochSecond % 60 == 0L))
    }
}
