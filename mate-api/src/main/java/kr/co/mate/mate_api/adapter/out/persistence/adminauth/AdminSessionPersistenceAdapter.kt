package kr.co.mate.mate_api.adapter.out.persistence.adminauth

import kr.co.mate.mate_api.adapter.out.persistence.adminaccount.toAdminAccount
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.application.port.out.adminauth.NewAdminSession
import kr.co.mate.mate_api.application.port.out.adminauth.StoredAdminSession
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_SESSIONS
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** 관리자 세션 표를 jOOQ로 읽고 쓴다. 세션을 읽을 때는 관리자 계정을 함께 읽어 사용 상태와 역할을 매번 새로 확인한다. */
@Repository
class AdminSessionPersistenceAdapter(
    private val dsl: DSLContext,
) : AdminSessionPort {
    /**
     * 세션을 발급할 계정을 공유 잠금으로 읽는다. 사용 중지 거래와 순서를 맞추기 위해서다.
     * - 로그인이 먼저 잠그면 사용 중지는 로그인 거래가 끝날 때까지 기다린 뒤 새 세션까지 함께 끝낸다.
     * - 사용 중지가 먼저 잠그면 이 조회가 기다렸다가 바뀐 상태를 다시 확인해 계정을 찾지 못한다.
     */
    override fun findActiveAccountByEmail(email: String): AdminAccount? =
        dsl
            .selectFrom(ADMIN_ACCOUNTS)
            .where(ADMIN_ACCOUNTS.EMAIL.eq(email))
            .and(ADMIN_ACCOUNTS.STATUS.eq(AdminAccountStatus.ACTIVE.name))
            .forShare()
            .fetchOne(::toAdminAccount)

    override fun insert(session: NewAdminSession) {
        dsl
            .insertInto(ADMIN_SESSIONS)
            .set(ADMIN_SESSIONS.ID, session.id)
            .set(ADMIN_SESSIONS.ADMIN_ACCOUNT_ID, session.adminAccountId)
            .set(ADMIN_SESSIONS.TOKEN_DIGEST, session.tokenDigest)
            .set(ADMIN_SESSIONS.CREATED_AT, session.createdAt)
            .set(ADMIN_SESSIONS.EXPIRES_AT, session.expiresAt)
            .execute()
    }

    /** 만료·종료·계정 사용 중지를 한 SQL 조건으로 걸러, 조건을 통과한 행만 계정과 함께 돌려준다. */
    override fun findUsable(
        sessionId: UUID,
        now: OffsetDateTime,
    ): StoredAdminSession? =
        dsl
            .select(listOf<Field<*>>(ADMIN_SESSIONS.ID, ADMIN_SESSIONS.TOKEN_DIGEST) + ADMIN_ACCOUNTS.fields())
            .from(ADMIN_SESSIONS)
            .join(ADMIN_ACCOUNTS)
            .on(ADMIN_ACCOUNTS.ID.eq(ADMIN_SESSIONS.ADMIN_ACCOUNT_ID))
            .where(ADMIN_SESSIONS.ID.eq(sessionId))
            .and(ADMIN_SESSIONS.REVOKED_AT.isNull)
            .and(ADMIN_SESSIONS.EXPIRES_AT.gt(now))
            .and(ADMIN_ACCOUNTS.STATUS.eq(AdminAccountStatus.ACTIVE.name))
            .fetchOne { row ->
                StoredAdminSession(
                    id = requireNotNull(row.get(ADMIN_SESSIONS.ID)),
                    tokenDigest = requireNotNull(row.get(ADMIN_SESSIONS.TOKEN_DIGEST)),
                    account = toAdminAccount(row.into(ADMIN_ACCOUNTS)),
                )
            }

    override fun revoke(
        sessionId: UUID,
        now: OffsetDateTime,
    ) {
        dsl
            .update(ADMIN_SESSIONS)
            .set(ADMIN_SESSIONS.REVOKED_AT, now)
            .where(ADMIN_SESSIONS.ID.eq(sessionId))
            .and(ADMIN_SESSIONS.REVOKED_AT.isNull)
            .execute()
    }

    override fun revokeAllForAccount(
        adminAccountId: Long,
        now: OffsetDateTime,
    ) {
        dsl
            .update(ADMIN_SESSIONS)
            // 잠금을 기다리는 사이 now보다 늦게 만들어진 세션도 있으므로, 종료 시각이 생성 시각보다 앞서지 않게 한다.
            .set(ADMIN_SESSIONS.REVOKED_AT, DSL.greatest(ADMIN_SESSIONS.CREATED_AT, DSL.`val`(now)))
            .where(ADMIN_SESSIONS.ADMIN_ACCOUNT_ID.eq(adminAccountId))
            .and(ADMIN_SESSIONS.REVOKED_AT.isNull)
            .execute()
    }
}
