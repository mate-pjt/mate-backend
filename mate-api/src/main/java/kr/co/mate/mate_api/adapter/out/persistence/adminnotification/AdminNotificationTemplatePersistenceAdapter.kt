package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTemplatePort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTemplateReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.SaveAdminNotificationTemplateCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.generated.jooq.tables.records.AdminNotificationTemplatesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_TEMPLATES
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 생성된 템플릿 table/record로 CRUD를 검사한다. 버전/no-op 판단은 application이 소유한다. */
@Repository
class AdminNotificationTemplatePersistenceAdapter(
    private val sql: AdminNotificationSqlExecutor,
) : AdminNotificationTemplatePort {
    private val table = ADMIN_NOTIFICATION_TEMPLATES

    /** 수정 거래에서만 FOR UPDATE를 사용하며 미리보기는 행을 잠그지 않는다. */
    override fun find(
        id: Long,
        lock: Boolean,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTemplateReadModel? =
        sql
            .fetch(budget) { dsl ->
                val query = dsl.selectFrom(table).where(table.ID.eq(id))
                if (lock) query.forUpdate() else query
            }.firstOrNull()
            ?.let(::read)

    override fun list(
        activeOnly: Boolean,
        size: Int,
        offset: Long,
        budget: AdminNotificationDbBudget,
    ): List<AdminNotificationTemplateReadModel> =
        sql
            .fetch(budget) { dsl ->
                dsl
                    .selectFrom(table)
                    .where(if (activeOnly) table.DISABLED_AT.isNull else DSL.trueCondition())
                    .orderBy(table.CREATED_AT.desc(), table.ID.desc())
                    .limit(size)
                    .offset(offset)
            }.map(::read)

    override fun count(
        activeOnly: Boolean,
        budget: AdminNotificationDbBudget,
    ): Long =
        requireNotNull(
            sql
                .fetch(budget) { dsl ->
                    dsl
                        .select(DSL.count().cast(Long::class.java))
                        .from(table)
                        .where(if (activeOnly) table.DISABLED_AT.isNull else DSL.trueCondition())
                }.single()
                .value1(),
        )

    override fun insert(
        command: SaveAdminNotificationTemplateCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTemplateReadModel =
        read(
            sql
                .fetch(budget) { dsl ->
                    dsl
                        .insertInto(table)
                        .set(table.NAME, command.template.name)
                        .set(table.TITLE, command.template.content.title)
                        .set(table.BODY, command.template.content.body)
                        .set(table.ACTION_PATH, command.template.content.actionPath)
                        .set(table.CREATED_PRINCIPAL, command.actor.principal)
                        .set(table.CREATED_OPERATOR_ID, command.actor.operatorId)
                        .set(table.UPDATED_PRINCIPAL, command.actor.principal)
                        .set(table.UPDATED_OPERATOR_ID, command.actor.operatorId)
                        .set(table.CREATED_AT, command.now)
                        .set(table.UPDATED_AT, command.now)
                        .returning()
                }.single(),
        )

    override fun update(
        id: Long,
        command: SaveAdminNotificationTemplateCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTemplateReadModel =
        read(
            sql
                .fetch(budget) { dsl ->
                    dsl
                        .update(table)
                        .set(table.NAME, command.template.name)
                        .set(table.TITLE, command.template.content.title)
                        .set(table.BODY, command.template.content.body)
                        .set(table.ACTION_PATH, command.template.content.actionPath)
                        .set(table.REVISION, table.REVISION.plus(1L))
                        .set(table.UPDATED_PRINCIPAL, command.actor.principal)
                        .set(table.UPDATED_OPERATOR_ID, command.actor.operatorId)
                        .set(table.UPDATED_AT, command.now)
                        .where(table.ID.eq(id))
                        .returning()
                }.single(),
        )

    override fun disable(
        id: Long,
        now: OffsetDateTime,
        actor: AdminNotificationActor,
        budget: AdminNotificationDbBudget,
    ) {
        sql
            .fetch(budget) { dsl ->
                dsl
                    .update(table)
                    .set(table.DISABLED_AT, now)
                    .set(table.UPDATED_AT, now)
                    .set(table.UPDATED_PRINCIPAL, actor.principal)
                    .set(table.UPDATED_OPERATOR_ID, actor.operatorId)
                    .set(table.REVISION, table.REVISION.plus(1L))
                    .where(table.ID.eq(id))
                    .returning(table.ID)
            }.single()
    }

    private fun read(row: AdminNotificationTemplatesRecord) =
        AdminNotificationTemplateReadModel(
            requireNotNull(row.id),
            requireNotNull(row.name),
            requireNotNull(row.title),
            requireNotNull(row.body),
            row.actionPath,
            requireNotNull(row.revision),
            row.disabledAt,
            requireNotNull(row.createdPrincipal),
            row.createdOperatorId,
            requireNotNull(row.updatedPrincipal),
            row.updatedOperatorId,
            requireNotNull(row.createdAt),
            requireNotNull(row.updatedAt),
        )
}
