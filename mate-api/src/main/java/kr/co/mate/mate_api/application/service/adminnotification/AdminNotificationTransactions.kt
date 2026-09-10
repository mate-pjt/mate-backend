package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.global.config.properties.AdminNotificationProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

/** API와 worker의 거래 시간은 같은 typed 설정을 사용한다. 연결 획득/commit 지연까지 강제 종료하지 않는다. */
@Component
class AdminNotificationTransactions(
    private val manager: PlatformTransactionManager,
    private val properties: AdminNotificationProperties,
) {
    val timeoutSeconds: Int = ((properties.transactionTimeoutMillis + 999) / 1000).toInt()

    /**
     * 현재 API 거래의 SQL 예산을 만든다.
     * @return typed 거래/잠금 한도를 사용하는 새 단조 시계 예산
     */
    fun budget(): AdminNotificationDbBudget = AdminNotificationDbBudget(properties.transactionTimeoutMillis, properties.lockTimeoutMillis)

    /**
     * worker의 한 단위를 독립 거래로 실행한다.
     * @param readOnly true는 후보 읽기이며 false는 처리권·전달·복구 저장이다.
     * @param remainingMillis 새 후보/claim은 전체 실행의 남은 예산을 전달한다. 이미 확보한 묶음의 마무리는 기본 거래 한도를 쓴다.
     * @param action 같은 거래의 SQL 예산을 받는 작업
     * @return commit까지 성공한 작업 결과. 빈 결과는 작업이 정상적으로 대상 없음으로 끝난 뜻이다.
     * @throws RuntimeException 블록/예산 실패는 rollback한다. commit 예외는 실제 저장 여부가 불명확할 수 있어
     * 호출자가 현재 저장 상태와 처리권을 다시 확인해야 한다.
     */
    fun <T : Any> execute(
        readOnly: Boolean,
        remainingMillis: Long = properties.transactionTimeoutMillis,
        action: (AdminNotificationDbBudget) -> T,
    ): T {
        require(remainingMillis > 0) { "관리자 알림 실행 예산이 소진됐습니다." }
        val allowedMillis = minOf(remainingMillis, properties.transactionTimeoutMillis)
        val budget = AdminNotificationDbBudget(allowedMillis, properties.lockTimeoutMillis)
        val template =
            TransactionTemplate(manager).apply {
                propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
                isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
                isReadOnly = readOnly
                timeout = ((allowedMillis + 999) / 1000).toInt()
            }
        return requireNotNull(
            template.execute {
                val result = action(budget)
                budget.remainingMillis()
                result
            },
        )
    }
}
