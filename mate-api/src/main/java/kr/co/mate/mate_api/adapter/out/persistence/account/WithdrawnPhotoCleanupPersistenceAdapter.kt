package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoCleanup
import kr.co.mate.mate_api.application.port.out.account.WithdrawnPhotoCleanupPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 파일을 지우는 동안에는 계정 잠금과 DB 연결을 점유하지 않는다. */
@Repository
class WithdrawnPhotoCleanupPersistenceAdapter(
    private val dsl: DSLContext,
) : WithdrawnPhotoCleanupPort {
    private val pending = ACCOUNTS.PROFILE_PHOTO_CLEANUP_AT
    private val withdrawn = ACCOUNTS.STATUS.eq(AccountStatus.WITHDRAWN.name).and(ACCOUNTS.DELETED_AT.isNotNull)

    override fun firstPending(): WithdrawnPhotoCleanup? =
        dsl
            .select(ACCOUNTS.ID, ACCOUNTS.DELETED_AT, pending)
            .from(ACCOUNTS)
            .where(withdrawn.and(pending.isNotNull))
            .orderBy(pending, ACCOUNTS.ID)
            .limit(1)
            .fetchOne { WithdrawnPhotoCleanup(requireNotNull(it.value1()), requireNotNull(it.value2()), requireNotNull(it.value3())) }

    override fun reschedule(
        task: WithdrawnPhotoCleanup,
        next: OffsetDateTime?,
    ) {
        // 여러 서버가 같은 버전을 지워도 먼저 완료한 작업의 재검사 예약을 보존한다.
        dsl
            .update(ACCOUNTS)
            .set(pending, next)
            .where(withdrawn.and(ACCOUNTS.ID.eq(task.accountId)))
            .and(pending.eq(task.scheduledAt))
            .execute()
    }
}
