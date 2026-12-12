package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDbBudget
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRetryReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationRetryRequestPort
import kr.co.mate.mate_api.application.port.out.adminnotification.ReopenAdminNotificationRecipientsCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.generated.jooq.tables.records.AdminNotificationRetryRequestsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_DISPATCHES
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_RETRY_REQUESTS
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** dispatch 잠금 아래 실패 행 갱신·카운터·불변 요청 결과를 같은 거래로 저장한다. */
@Repository
class AdminNotificationRetryRequestAdapter(
    private val sql: AdminNotificationSqlExecutor,
) : AdminNotificationRetryRequestPort {
    private val requests = ADMIN_NOTIFICATION_RETRY_REQUESTS
    private val dispatches = ADMIN_NOTIFICATION_DISPATCHES

    override fun find(
        dispatchId: Long,
        requestKey: UUID,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationRetryReadModel? =
        sql
            .fetch(budget) { dsl ->
                dsl.selectFrom(requests).where(requests.DISPATCH_ID.eq(dispatchId)).and(requests.REQUEST_KEY.eq(requestKey))
            }.firstOrNull()
            ?.let(::read)

    /** 실패 명단을 한 UPDATE로 재개하고 DB에서 집계한 전이 수만 읽는다. 일부만 LIMIT으로 재개하지 않는다. */
    override fun reopen(
        command: ReopenAdminNotificationRecipientsCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationRetryReadModel {
        val changed =
            requireNotNull(
                sql
                    .fetch(
                        budget,
                        """
                        WITH changed AS (
                            UPDATE admin_notification_recipients SET status = 'PENDING', attempt_count = 0,
                                failure_code = NULL, claim_token = NULL, lease_expires_at = NULL,
                                next_attempt_at = ?::timestamptz, updated_at = ?::timestamptz
                            WHERE dispatch_id = ? AND status = 'FAILED' RETURNING 1
                        )
                        SELECT count(*) AS changed_count FROM changed
                        """.trimIndent(),
                        command.now,
                        command.now,
                        command.dispatchId,
                    ).single()
                    .get("changed_count", Long::class.java),
            )
        check(changed > 0 && changed == command.expectedFailedCount) { "잠근 발송과 실패 대상 전이 수가 다릅니다." }

        // 실제 전이 수와 잠근 버전을 모두 비교해 잘못된 집계를 정상 재처리로 확정하지 않는다.
        val updated =
            sql
                .fetch(budget) { dsl ->
                    dsl
                        .update(dispatches)
                        .set(dispatches.FAILED_COUNT, dispatches.FAILED_COUNT.minus(changed))
                        .set(dispatches.STATUS, "PROCESSING")
                        .set(dispatches.REVISION, dispatches.REVISION.plus(1L))
                        .set(dispatches.RECOVERY_ROUND, dispatches.RECOVERY_ROUND.plus(1L))
                        .set(dispatches.COMPLETED_AT, null as OffsetDateTime?)
                        .set(dispatches.NEXT_PROCESS_AT, command.now)
                        .where(dispatches.ID.eq(command.dispatchId))
                        .and(dispatches.REVISION.eq(command.expectedRevision))
                        .and(dispatches.FAILED_COUNT.eq(changed))
                        .and(dispatches.STATUS.`in`("FAILED", "PARTIALLY_FAILED"))
                        .returning(dispatches.REVISION, dispatches.RECOVERY_ROUND)
                }.singleOrNull() ?: error("잠근 발송의 재처리 갱신이 일치하지 않습니다.")

        // 요청 결과는 현재 발송을 다시 조회하지 않고 이 행에서 그대로 재사용할 수 있게 보존한다.
        return sql
            .fetch(budget) { dsl ->
                dsl
                    .insertInto(requests)
                    .set(requests.DISPATCH_ID, command.dispatchId)
                    .set(requests.REQUEST_KEY, command.requestKey)
                    .set(requests.REQUEST_HASH, command.requestHash)
                    .set(requests.EXPECTED_REVISION, command.expectedRevision)
                    .set(requests.ACCEPTED_REVISION, requireNotNull(updated.revision))
                    .set(requests.ACCEPTED_RECIPIENT_COUNT, changed)
                    .set(requests.RECOVERY_ROUND, requireNotNull(updated.recoveryRound))
                    .set(requests.CREATED_PRINCIPAL, command.actor.principal)
                    .set(requests.CREATED_OPERATOR_ID, command.actor.operatorId)
                    .set(requests.CREATED_AT, command.now)
                    .returning()
            }.single()
            .let(::read)
    }

    private fun read(row: AdminNotificationRetryRequestsRecord) =
        AdminNotificationRetryReadModel(
            requireNotNull(row.dispatchId),
            requireNotNull(row.requestKey),
            requireNotNull(row.requestHash),
            requireNotNull(row.acceptedRecipientCount),
            requireNotNull(row.acceptedRevision),
            requireNotNull(row.recoveryRound),
            AdminNotificationActor(requireNotNull(row.createdPrincipal), row.createdOperatorId),
            requireNotNull(row.createdAt),
        )
}
