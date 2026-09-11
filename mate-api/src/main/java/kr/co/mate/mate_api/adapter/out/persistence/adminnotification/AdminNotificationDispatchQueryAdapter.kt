package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchQueryPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchSummaryReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRecipientReadQuery
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationRecipientStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_DISPATCHES
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_RECIPIENTS
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 목록은 본문 열을 제외하고 cursor 조회는 상태/ID index에 맞춰 제한한다. */
@Repository
class AdminNotificationDispatchQueryAdapter(
    private val sql: AdminNotificationSqlExecutor,
) : AdminNotificationDispatchQueryPort {
    private val dispatches = ADMIN_NOTIFICATION_DISPATCHES
    private val recipients = ADMIN_NOTIFICATION_RECIPIENTS

    override fun exists(
        dispatchId: Long,
        budget: AdminNotificationDbBudget,
    ): Boolean =
        requireNotNull(
            sql
                .fetch(budget) { dsl ->
                    dsl.select(DSL.exists(DSL.selectOne().from(dispatches).where(dispatches.ID.eq(dispatchId))))
                }.single()
                .value1(),
        )

    override fun list(
        status: AdminNotificationDispatchStatus?,
        size: Int,
        offset: Long,
        budget: AdminNotificationDbBudget,
    ): List<AdminNotificationDispatchSummaryReadModel> =
        sql
            .fetch(budget) { dsl ->
                dsl
                    .select(AdminNotificationDispatchRecordMapper.summaryFields)
                    .from(dispatches)
                    .where(if (status == null) DSL.trueCondition() else dispatches.STATUS.eq(status.name))
                    .orderBy(dispatches.CONFIRMED_AT.desc(), dispatches.ID.desc())
                    .limit(size)
                    .offset(offset)
            }.map(AdminNotificationDispatchRecordMapper::summary)

    override fun count(
        status: AdminNotificationDispatchStatus?,
        budget: AdminNotificationDbBudget,
    ): Long =
        requireNotNull(
            sql
                .fetch(budget) { dsl ->
                    dsl
                        .select(DSL.count().cast(Long::class.java))
                        .from(dispatches)
                        .where(if (status == null) DSL.trueCondition() else dispatches.STATUS.eq(status.name))
                }.single()
                .value1(),
        )

    override fun recipients(
        query: AdminNotificationRecipientReadQuery,
        budget: AdminNotificationDbBudget,
    ): List<AdminNotificationRecipientReadModel> =
        sql
            .fetch(budget) { dsl ->
                dsl
                    .select(
                        recipients.ACCOUNT_ID,
                        recipients.STATUS,
                        recipients.ATTEMPT_COUNT,
                        recipients.TOTAL_ATTEMPT_COUNT,
                        recipients.FAILURE_CODE,
                    ).from(recipients)
                    .where(recipients.DISPATCH_ID.eq(query.dispatchId))
                    .and(if (query.afterAccountId == null) DSL.trueCondition() else recipients.ACCOUNT_ID.gt(query.afterAccountId))
                    .and(if (query.status == null) DSL.trueCondition() else recipients.STATUS.eq(query.status.name))
                    .orderBy(recipients.ACCOUNT_ID.asc())
                    .limit(query.limit)
            }.map { row ->
                AdminNotificationRecipientReadModel(
                    requireNotNull(row[recipients.ACCOUNT_ID]),
                    AdminNotificationRecipientStatus.valueOf(requireNotNull(row[recipients.STATUS])),
                    requireNotNull(row[recipients.ATTEMPT_COUNT]),
                    requireNotNull(row[recipients.TOTAL_ATTEMPT_COUNT]),
                    row[recipients.FAILURE_CODE],
                )
            }
}
