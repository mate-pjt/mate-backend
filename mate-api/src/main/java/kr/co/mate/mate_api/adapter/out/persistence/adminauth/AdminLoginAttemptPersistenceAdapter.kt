package kr.co.mate.mate_api.adapter.out.persistence.adminauth

import kr.co.mate.mate_api.application.port.out.adminauth.AdminLoginAttemptPort
import kr.co.mate.mate_api.application.port.out.adminauth.RecentLoginFailures
import kr.co.mate.mate_api.domain.adminauth.AdminLoginResult
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_LOGIN_ATTEMPTS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 관리자 로그인 시도 표를 jOOQ로 읽고 쓴다. */
@Repository
class AdminLoginAttemptPersistenceAdapter(
    private val dsl: DSLContext,
) : AdminLoginAttemptPort {
    /** (client_ip, occurred_at) 인덱스로 한 IP의 기간 안 행만 읽는다. */
    override fun recentFailures(
        clientIp: String,
        since: OffsetDateTime,
    ): RecentLoginFailures {
        val failures = AdminLoginResult.entries.filter { it.countsAsFailure }.map { it.name }
        val row =
            dsl
                .select(DSL.count(), DSL.min(ADMIN_LOGIN_ATTEMPTS.OCCURRED_AT))
                .from(ADMIN_LOGIN_ATTEMPTS)
                .where(ADMIN_LOGIN_ATTEMPTS.CLIENT_IP.eq(clientIp))
                .and(ADMIN_LOGIN_ATTEMPTS.OCCURRED_AT.ge(since))
                .and(ADMIN_LOGIN_ATTEMPTS.RESULT.`in`(failures))
                .fetchSingle()
        return RecentLoginFailures(row.value1(), row.value2())
    }

    override fun record(
        adminAccountId: Long?,
        clientIp: String,
        result: AdminLoginResult,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(ADMIN_LOGIN_ATTEMPTS)
            .set(ADMIN_LOGIN_ATTEMPTS.ADMIN_ACCOUNT_ID, adminAccountId)
            .set(ADMIN_LOGIN_ATTEMPTS.CLIENT_IP, clientIp)
            .set(ADMIN_LOGIN_ATTEMPTS.RESULT, result.name)
            .set(ADMIN_LOGIN_ATTEMPTS.OCCURRED_AT, now)
            .execute()
    }
}
