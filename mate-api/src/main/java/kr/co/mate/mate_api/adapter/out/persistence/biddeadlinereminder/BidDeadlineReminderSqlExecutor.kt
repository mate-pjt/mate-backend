package kr.co.mate.mate_api.adapter.out.persistence.biddeadlinereminder

import kr.co.mate.mate_api.application.port.out.biddeadlinereminder.BidDeadlineReminderDbBudget
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.Result
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager

/** 각 SQL의 실행·잠금 대기 제한을 현재 트랜잭션에만 적용한다. */
@Component
class BidDeadlineReminderSqlExecutor(
    private val dsl: DSLContext,
) {
    /**
     * 값 바인딩을 사용한 SQL에 남은 실행 시간과 잠금 대기 제한을 적용한다.
     * 연결 획득이나 커밋의 네트워크 지연까지 강제로 종료하는 보장은 아니다.
     * @param budget 애플리케이션이 정한 트랜잭션 예산
     * @param sql adapter가 소유하는 고정 SQL. 사용자 값을 문자열로 결합하지 않는다.
     * @param bindings 제한된 ID 배열·시각 등 바인딩 값
     * @return SQL 결과. 행이 없으면 빈 결과
     * @throws IllegalStateException 실제 트랜잭션 밖이거나 예산 소진이면 실패한다. DB 오류도 그대로 전파한다.
     */
    fun fetch(
        budget: BidDeadlineReminderDbBudget,
        sql: String,
        vararg bindings: Any?,
    ): Result<Record> {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "마감 알림 SQL은 transaction 안에서 실행해야 합니다." }
        val remaining = budget.remainingMillis()
        // true는 SET LOCAL과 같아 커밋·롤백 뒤 반환한 연결에 이 설정이 남지 않는다.
        dsl
            .query(
                "select set_config('statement_timeout', ?, true), set_config('lock_timeout', ?, true)",
                "${remaining}ms",
                "${minOf(remaining, budget.lockTimeoutMillis)}ms",
            ).queryTimeout(((remaining + 999) / 1000).toInt())
            .execute()
        val queryRemaining = budget.remainingMillis()
        return dsl.resultQuery(sql, *bindings).queryTimeout(((queryRemaining + 999) / 1000).toInt()).fetch()
    }
}
