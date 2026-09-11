package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.FinishAdminNotificationDispatchCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.ReserveAdminNotificationDispatchCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_DISPATCHES
import org.springframework.stereotype.Repository
import java.util.UUID

/** 요청 키의 즉시 unique와 선택 대상의 지연 FK를 사용해 키 소유권부터 확보한다. */
@Repository
class AdminNotificationDispatchPersistenceAdapter(
    private val sql: AdminNotificationSqlExecutor,
) : AdminNotificationDispatchPort {
    private val table = ADMIN_NOTIFICATION_DISPATCHES

    override fun findByKey(
        requestKey: UUID,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationDispatchReadModel? =
        sql
            .fetch(budget) { it.selectFrom(table).where(table.REQUEST_KEY.eq(requestKey)) }
            .firstOrNull()
            ?.let(AdminNotificationDispatchRecordMapper::detail)

    /** 충돌 arbiter는 지연되지 않는 request_key만 지정한다. 다른 제약 오류를 정상 중복으로 삼키지 않는다. */
    override fun reserve(
        command: ReserveAdminNotificationDispatchCommand,
        budget: AdminNotificationDbBudget,
    ): Long? =
        sql
            .fetch(budget) { dsl ->
                dsl
                    .insertInto(table)
                    .set(table.REQUEST_KEY, command.requestKey)
                    .set(table.REQUEST_HASH, command.requestHash)
                    .set(table.TARGET_TYPE, command.target.type.name)
                    .set(table.COMPANY_ID, command.target.companyId)
                    .set(table.ACCOUNT_ID, command.target.accountId)
                    .set(table.TARGET_SUMMARY, "확정 준비 중")
                    .set(table.TITLE, command.content.title)
                    .set(table.BODY, command.content.body)
                    .set(table.ACTION_PATH, command.content.actionPath)
                    .set(table.CREATED_PRINCIPAL, command.actor.principal)
                    .set(table.CREATED_OPERATOR_ID, command.actor.operatorId)
                    .set(table.CONFIRMED_AT, command.now)
                    .set(table.NEXT_PROCESS_AT, command.now)
                    .onConflict(table.REQUEST_KEY)
                    .doNothing()
                    .returning(table.ID)
            }.firstOrNull()
            ?.id

    override fun finish(
        command: FinishAdminNotificationDispatchCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationDispatchReadModel =
        sql
            .fetch(budget) { dsl ->
                dsl
                    .update(table)
                    .set(table.RECIPIENT_COUNT, command.recipientCount)
                    .set(table.TARGET_SUMMARY, command.targetSummary)
                    .set(table.SOURCE_TEMPLATE_ID, command.source?.id)
                    .set(table.SOURCE_TEMPLATE_NAME, command.source?.name)
                    .set(table.SOURCE_TEMPLATE_REVISION, command.source?.revision)
                    .where(table.ID.eq(command.dispatchId))
                    .and(table.RECIPIENT_COUNT.eq(0L))
                    .returning()
            }.single()
            .let(AdminNotificationDispatchRecordMapper::detail)

    /** dispatch 잠금은 이후 recipient 잠금/변경보다 먼저 확보한다. */
    override fun find(
        id: Long,
        lock: Boolean,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationDispatchReadModel? =
        sql
            .fetch(budget) { dsl ->
                val query = dsl.selectFrom(table).where(table.ID.eq(id))
                if (lock) query.forUpdate() else query
            }.firstOrNull()
            ?.let(AdminNotificationDispatchRecordMapper::detail)
}
