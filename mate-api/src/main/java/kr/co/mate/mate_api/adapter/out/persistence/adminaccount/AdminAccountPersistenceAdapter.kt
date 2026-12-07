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
    override fun findAll(): List<AdminAccount> = dsl.selectFrom(ADMIN_ACCOUNTS).orderBy(ADMIN_ACCOUNTS.ID).fetch(::toAdminAccount)

    override fun findByIdForShare(adminAccountId: Long): AdminAccount? =
        dsl
            .selectFrom(ADMIN_ACCOUNTS)
            .where(ADMIN_ACCOUNTS.ID.eq(adminAccountId))
            .forShare()
            .fetchOne()
            ?.let(::toAdminAccount)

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
            ?.let(::toAdminAccount)

    /**
     * 대상 행과 사용 중인 최고 관리자 행을 한 문장에서 id 순서로 FOR UPDATE 잠근다.
     * 잠금 순서가 항상 같아 동시 요청끼리 교착되지 않는다. 먼저 끝난 거래가 최고 관리자를 내렸다면,
     * 기다리던 거래는 잠금을 얻을 때 조건을 다시 확인해 그 행을 빼고 센다.
     */
    override fun lockWithActiveSuperAdmins(adminAccountId: Long): List<AdminAccount> =
        dsl
            .selectFrom(ADMIN_ACCOUNTS)
            .where(
                ADMIN_ACCOUNTS.ID.eq(adminAccountId).or(
                    ADMIN_ACCOUNTS.ROLE
                        .eq(AdminRole.SUPER_ADMIN.name)
                        .and(ADMIN_ACCOUNTS.STATUS.eq(AdminAccountStatus.ACTIVE.name)),
                ),
            ).orderBy(ADMIN_ACCOUNTS.ID)
            .forUpdate()
            .fetch(::toAdminAccount)

    override fun update(
        adminAccountId: Long,
        role: AdminRole,
        status: AdminAccountStatus,
        now: OffsetDateTime,
    ): AdminAccount =
        dsl
            .update(ADMIN_ACCOUNTS)
            .set(ADMIN_ACCOUNTS.ROLE, role.name)
            .set(ADMIN_ACCOUNTS.STATUS, status.name)
            .set(ADMIN_ACCOUNTS.UPDATED_AT, now)
            .where(ADMIN_ACCOUNTS.ID.eq(adminAccountId))
            .returning()
            .fetchOne()
            ?.let(::toAdminAccount)
            ?: error("잠근 관리자 계정을 갱신하지 못했습니다. adminAccountId=$adminAccountId")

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
}

/** 관리자 계정 행을 도메인 계정으로 바꾼다. 관리자 세션 조회도 같은 변환을 쓴다. */
internal fun toAdminAccount(record: AdminAccountsRecord): AdminAccount =
    AdminAccount(
        id = requireNotNull(record.id),
        email = requireNotNull(record.email),
        role = AdminRole.valueOf(requireNotNull(record.role)),
        status = AdminAccountStatus.valueOf(requireNotNull(record.status)),
        createdBy = requireNotNull(record.createdBy),
        createdAt = requireNotNull(record.createdAt),
        updatedAt = requireNotNull(record.updatedAt),
    )
