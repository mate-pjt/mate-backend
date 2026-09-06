package kr.co.mate.mate_api.application.service.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderDbBudget
import kr.co.mate.mate_api.global.config.properties.BidDeadlineReminderProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate

/** 조회·전달마다 독립 Spring 트랜잭션을 만들며 커밋 완료 후에만 결과를 반환한다. */
@Component
class BidDeadlineReminderTransactions(
    private val manager: PlatformTransactionManager,
    private val properties: BidDeadlineReminderProperties,
) {
    /**
     * 단위 DB 작업에 남은 시간 제한을 적용하고 작업 뒤에도 소진 여부를 확인한다.
     * 연결 획득·커밋의 네트워크 지연까지 강제로 종료하지는 않는다.
     * @param readOnly true는 후보/수신자 조회, false는 잠금과 알림·전달 쓰기다.
     * @param remainingMillis 전체 실행에서 남은 양의 밀리초
     * @param action 현재 트랜잭션에 한정된 예산으로 수행할 DB 작업
     * @return 트랜잭션 커밋이 완료된 작업 결과
     * @throws RuntimeException DB·시간 제한·커밋 실패 시 롤백하고 호출자에게 전파한다.
     */
    fun <T : Any> execute(
        readOnly: Boolean,
        remainingMillis: Long,
        action: (BidDeadlineReminderDbBudget) -> T,
    ): T {
        require(remainingMillis > 0)
        val timeout = minOf(remainingMillis, properties.transactionTimeoutMillis)
        val budget = BidDeadlineReminderDbBudget(timeout, properties.lockTimeoutMillis)
        val template =
            TransactionTemplate(manager).apply {
                propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
                isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
                isReadOnly = readOnly
                setTimeout(((timeout + 999) / 1000).toInt())
            }
        return requireNotNull(
            template.execute {
                val result = action(budget)
                // 쿼리 뒤 문구 생성 등도 예산을 넘겼다면 저장 트랜잭션을 커밋하지 않는다.
                budget.remainingMillis()
                result
            },
        )
    }
}
