package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.ExecuteListener
import org.jooq.ExecuteListenerProvider
import org.jooq.Record
import org.jooq.Result
import org.jooq.ResultQuery
import org.jooq.conf.SettingsTools
import org.jooq.exception.DataAccessException
import org.jooq.impl.DSL
import org.springframework.boot.jooq.autoconfigure.ExceptionTranslatorExecuteListener
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.dao.DataAccessException as SpringDataAccessException

/** 고정 SQL에 값을 bind하고 실행 한도를 같은 거래 안에서만 적용한다. */
@Component
class AdminNotificationSqlExecutor(
    dsl: DSLContext,
) {
    // 설정만 복제하고 Spring의 connection/transaction provider는 유지한다.
    // 자동 LoggerListener 등록을 막아 DEBUG에서도 bind 값과 결과행이 기록되지 않게 한다.
    private val privateDsl =
        DSL.using(
            dsl.configuration().derive(SettingsTools.clone(dsl.settings()).withExecuteLogging(false)).apply {
                // Boot translator는 연결된 SQLException 원문을 먼저 ERROR로 기록할 수 있어 이 복제본에서만 제외한다.
                // 다른 provider는 실행마다 원래 방식으로 생성하며 연결/거래 provider도 유지한다.
                set(
                    *dsl
                        .configuration()
                        .executeListenerProviders()
                        .map { original ->
                            ExecuteListenerProvider {
                                val listener = original.provide()
                                if (listener is ExceptionTranslatorExecuteListener) object : ExecuteListener {} else listener
                            }
                        }.toTypedArray(),
                )
            },
        )

    /**
     * 고정 SQL에 거래의 남은 시간과 잠금 한도를 적용한다. 연결 획득/commit 네트워크까지 강제 종료하는 보장은 아니다.
     * @param budget application이 같은 거래의 첫 조회 전에 만든 실행 예산
     * @param sql adapter가 소유한 고정 SQL. 사용자 값은 문자열에 결합하지 않는다.
     * @param bindings 별도로 바인딩할 검증된 값
     * @return DB 결과. 일치 행이 없을 때만 빈 결과
     * @throws MateException DB 실패는 원문 SQL/값/예외 cause를 제거한 일반 5xx로 전파한다.
     * @throws IllegalStateException 실제 거래가 없거나 예산이 소진된 경우
     */
    fun fetch(
        budget: AdminNotificationDbBudget,
        sql: String,
        vararg bindings: Any?,
    ): Result<Record> = fetch(budget) { it.resultQuery(sql, *bindings) }

    /**
     * 생성된 jOOQ 필드로 구성한 조회도 같은 비노출·실행 한도를 적용한다.
     * @param budget 현재 거래의 남은 시간
     * @param query 비노출 설정의 DSLContext로 만들 실행문. 공유 DSLContext의 query를 반환하지 않는다.
     * @return 실행 결과. 실제 조회행이 없으면 빈 결과
     * @throws MateException DB 실패는 원문을 제거한 일반 5xx로 전파한다.
     * @throws IllegalStateException 거래가 없거나 실행 시간이 소진된 경우
     */
    fun <R : Record> fetch(
        budget: AdminNotificationDbBudget,
        query: (DSLContext) -> ResultQuery<R>,
    ): Result<R> {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "관리자 알림 SQL에는 거래가 필요합니다." }
        val remaining = budget.remainingMillis()
        try {
            // 거래 종료 뒤 pool 연결에 설정이 남지 않도록 SET LOCAL에 해당하는 true를 사용한다.
            privateDsl
                .query(
                    "select set_config('statement_timeout', ?, true), set_config('lock_timeout', ?, true)",
                    "${remaining}ms",
                    "${minOf(remaining, budget.lockTimeoutMillis)}ms",
                ).queryTimeout(((remaining + 999) / 1000).toInt())
                .execute()
            val queryRemaining = budget.remainingMillis()
            return query(privateDsl).queryTimeout(((queryRemaining + 999) / 1000).toInt()).fetch()
        } catch (_: DataAccessException) {
            // 전역 오류 로거까지 개인 문구/검색어가 포함된 SQL 예외를 넘기지 않는다.
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        } catch (_: SpringDataAccessException) {
            // 다른 보존된 listener가 Spring 오류를 만들더라도 원문/cause를 호출자에게 넘기지 않는다.
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
    }
}
