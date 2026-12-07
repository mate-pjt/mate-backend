package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.adapter.out.persistence.notification.AccountNotificationAvailableAt
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 재검토 판정 때 현재 검토 담당자의 알림을 최신 미확인 상태로 되돌린다. */
@Component
internal class CompanyRegistrationDisputeReviewerNotificationWriter(
    private val dsl: DSLContext,
) {
    /**
     * 현재 회사 병합 검토 권한이 있는 활성 구성원의 재검토 알림을 갱신한다.
     *
     * @param caseId 다시 검토할 회사 등록 이의제기 사건 ID
     * @param verifiedCompanyId 현재 검토 담당자를 찾을 확인된 회사 ID
     * @param now 알림을 다시 미확인 상태로 전환한 서버 시각
     *
     * 같은 계정·사건의 기존 알림이 있으면 새 행을 만들지 않고 생성 시각을 갱신하며 읽음 상태를 해제한다.
     */
    fun refresh(
        caseId: Long,
        verifiedCompanyId: Long,
        now: OffsetDateTime,
    ) {
        val accountIds =
            dsl
                .selectDistinct(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_MEMBERSHIP_PERMISSIONS)
                .on(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(verifiedCompanyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(CompanyPermission.COMPANY_MERGE_REVIEW.name))
                .fetchSet(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
                .filterNotNull()
        if (accountIds.isEmpty()) return
        val deduplicationKey = "${AccountNotificationType.COMPANY_MERGE_REQUEST_RECEIVED.name}:$caseId"
        dsl
            .batch(
                accountIds.map { accountId ->
                    dsl
                        .insertInto(ACCOUNT_NOTIFICATIONS)
                        .set(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID, accountId)
                        .set(ACCOUNT_NOTIFICATIONS.TYPE, AccountNotificationType.COMPANY_MERGE_REQUEST_RECEIVED.name)
                        .set(ACCOUNT_NOTIFICATIONS.RESOURCE_ID, caseId)
                        // 기존 type+resource 사건 key를 명시해 재검토도 같은 알림 행을 unread로 되돌린다.
                        .set(ACCOUNT_NOTIFICATIONS.DEDUPLICATION_KEY, deduplicationKey)
                        .set(ACCOUNT_NOTIFICATIONS.CREATED_AT, now)
                        .set(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT, AccountNotificationAvailableAt.field(accountId, now))
                        .onConflict(
                            ACCOUNT_NOTIFICATIONS.ACCOUNT_ID,
                            ACCOUNT_NOTIFICATIONS.DEDUPLICATION_KEY,
                        ).doUpdate()
                        .set(ACCOUNT_NOTIFICATIONS.CREATED_AT, now)
                        // 다시 알리는 시각 기준으로 야간 보류 여부도 새로 정한다.
                        .set(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT, DSL.excluded(ACCOUNT_NOTIFICATIONS.AVAILABLE_AT))
                        .set(ACCOUNT_NOTIFICATIONS.READ_AT, null as OffsetDateTime?)
                },
            ).execute()
    }
}
