package kr.co.mate.mate_api.adapter.out.persistence.adminaccount

import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.generated.jooq.tables.records.AdminAccountsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_ACCOUNT_EVENTS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 관리자 계정과 변경 이력 표를 jOOQ로 읽고 쓴다. */
@Repository
class AdminAccountPersistenceAdapter(
    private val dsl: DSLContext,
) : AdminAccountPort {
    override fun findAll(): List<AdminAccount> = dsl.selectFrom(ADMIN_ACCOUNTS).orderBy(ADMIN_ACCOUNTS.ID).fetch(::toAccount)

    /** 이메일 unique 제약에 부딪히면 ON CONFLICT DO NOTHING으로 행 없이 끝나므로, 동시 추가에서도 거래를 깨지 않고 null을 돌려준다. */
    override fun insertIfAbsent(
        email: String,
        role: AdminRole,
        createdBy: String,
        now: OffsetDateTime,
    ): AdminAccount? =
        dsl
            .insertInto(ADMIN_ACCOUNTS)
            .set(ADMIN_ACCOUNTS.EMAIL, email)
            .set(ADMIN_ACCOUNTS.ROLE, role.name)
            .set(ADMIN_ACCOUNTS.STATUS, AdminAccountStatus.ACTIVE.name)
            .set(ADMIN_ACCOUNTS.CREATED_BY, createdBy)
            .set(ADMIN_ACCOUNTS.CREATED_AT, now)
            .set(ADMIN_ACCOUNTS.UPDATED_AT, now)
            .onConflict(ADMIN_ACCOUNTS.EMAIL)
            .doNothing()
            .returning()
            .fetchOne()
            ?.let(::toAccount)

    override fun appendEvent(
        account: AdminAccount,
        action: AdminAccountAction,
        actor: String,
        now: OffsetDateTime,
    ) {
        dsl
            .insertInto(ADMIN_ACCOUNT_EVENTS)
            .set(ADMIN_ACCOUNT_EVENTS.ADMIN_ACCOUNT_ID, account.id)
            .set(ADMIN_ACCOUNT_EVENTS.ACTION, action.name)
            .set(ADMIN_ACCOUNT_EVENTS.ROLE, account.role.name)
            .set(ADMIN_ACCOUNT_EVENTS.STATUS, account.status.name)
            .set(ADMIN_ACCOUNT_EVENTS.ACTOR_PRINCIPAL, actor)
            .set(ADMIN_ACCOUNT_EVENTS.OCCURRED_AT, now)
            .execute()
    }

    private fun toAccount(record: AdminAccountsRecord): AdminAccount =
        AdminAccount(
            id = requireNotNull(record.id),
            email = requireNotNull(record.email),
            role = AdminRole.valueOf(requireNotNull(record.role)),
            status = AdminAccountStatus.valueOf(requireNotNull(record.status)),
            createdBy = requireNotNull(record.createdBy),
            createdAt = requireNotNull(record.createdAt),
            updatedAt = requireNotNull(record.updatedAt),
        )
}
