package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties

/** 접수·claim 한도와 별도로 기본 비활성인 영속 복구 스케줄러를 설정한다. 원천 API 호출 예산은 아니다. */
@ConfigurationProperties(prefix = "mate.nara.range-collection")
data class NaraRangeCollectionProperties(
    val enabled: Boolean = false,
    val queueDeadlineDays: Int = 7,
    val maxRequestsPerMinute: Int = 10,
    val maxActiveRequestsPerActor: Int = 20,
    val processingTimeoutSeconds: Int = 1800,
    val leaseSeconds: Int = 120,
    val dispatchEnabled: Boolean = false,
    val recoveryBatchSize: Int = 100,
) {
    init {
        require(queueDeadlineDays in 1..30)
        require(maxRequestsPerMinute > 0 && maxActiveRequestsPerActor > 0)
        require(processingTimeoutSeconds in 60..86400)
        require(leaseSeconds in 30..900 && leaseSeconds <= processingTimeoutSeconds)
        require(recoveryBatchSize in 1..100)
    }
}
