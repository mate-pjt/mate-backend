package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDispatchPort
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager

/** 영속 실행권 예약→잠금 없는 HTTP→현재 실행권 결과 저장 순서를 소유한다. HTTP 자체를 재시도하지 않는다. */
@Service
class NaraRangeDispatchCoordinator(
    private val transactions: NaraRangeDispatchTransactions,
    private val dispatch: NaraRangeDispatchPort,
) {
    /**
     * 실제 대상에 지금 허용된 HTTP 하나만 실행한다.
     * @param targetId scheduler가 선택한 대상 ID다.
     * @return 실제 HTTP를 호출했으면 true이며 제출/수집 성공을 뜻하지 않는다.
     * @throws IllegalStateException caller가 DB transaction을 유지한 채 외부 호출하려 하면 실행 전에 거절한다.
     */
    fun dispatch(targetId: Long): Boolean {
        check(!TransactionSynchronizationManager.isActualTransactionActive()) { "Range dispatch requires no ambient transaction" }
        val work = transactions.reserve(targetId) ?: return false
        val outcome = dispatch.execute(work)
        transactions.finish(work, outcome)
        return true
    }
}
