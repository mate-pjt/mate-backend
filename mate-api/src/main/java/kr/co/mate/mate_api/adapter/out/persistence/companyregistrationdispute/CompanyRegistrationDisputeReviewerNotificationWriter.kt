package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_NOTIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 재검토 판정 때 현재 검토 담당자의 알림을 최신 미확인 상태로 되돌린다. */
@Component
internal class CompanyRegistrationDisputeReviewerNotificationWriter(
    private val dsl: DSLContext,
) {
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
        dsl
            .batch(
                accountIds.map { accountId ->
                    dsl
                        .insertInto(ACCOUNT_NOTIFICATIONS)
                        .set(ACCOUNT_NOTIFICATIONS.ACCOUNT_ID, accountId)
                        .set(ACCOUNT_NOTIFICATIONS.TYPE, AccountNotificationType.COMPANY_MERGE_REQUEST_RECEIVED.name)
                        .set(ACCOUNT_NOTIFICATIONS.RESOURCE_ID, caseId)
                        .set(ACCOUNT_NOTIFICATIONS.CREATED_AT, now)
                        .onConflict(
                            ACCOUNT_NOTIFICATIONS.ACCOUNT_ID,
                            ACCOUNT_NOTIFICATIONS.TYPE,
                            ACCOUNT_NOTIFICATIONS.RESOURCE_ID,
                        ).doUpdate()
                        .set(ACCOUNT_NOTIFICATIONS.CREATED_AT, now)
                        .set(ACCOUNT_NOTIFICATIONS.READ_AT, null as OffsetDateTime?)
                },
            ).execute()
    }
}
