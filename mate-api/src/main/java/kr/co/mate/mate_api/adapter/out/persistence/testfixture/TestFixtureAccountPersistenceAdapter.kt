package kr.co.mate.mate_api.adapter.out.persistence.testfixture

import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureAccountPort
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/** 테스트 계정 메일로 advisory lock을 잡고 계정 ID를 찾는다. accounts.email은 유일하지 않아 잠금으로 중복 생성을 막는다. */
@Component
@TestFixtureEnabled
class TestFixtureAccountPersistenceAdapter(
    private val dsl: DSLContext,
) : TestFixtureAccountPort {
    override fun lockAndFindIdByEmail(email: String): Long? {
        dsl.fetch("SELECT pg_advisory_xact_lock(hashtext(?))", "$LOCK_PREFIX$email")
        return dsl
            .select(ACCOUNTS.ID)
            .from(ACCOUNTS)
            .where(ACCOUNTS.EMAIL.eq(email))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .orderBy(ACCOUNTS.ID.asc())
            .limit(1)
            .fetchOne(ACCOUNTS.ID)
    }
}

private const val LOCK_PREFIX = "mate-test-fixture-account:"
