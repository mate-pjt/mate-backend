package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 기존 알림 저장소에 case별 한 번만 필요한 사용자 알림을 보낸다. */
@Component
class CompanyMergeNotificationWriter(
    private val dsl: DSLContext,
    private val notifications: AccountNotificationPort,
) {
    fun notifySourceMembers(
        caseId: Long,
        type: AccountNotificationType,
        now: OffsetDateTime,
    ) {
        val accountIds =
            dsl
                .select(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID)
                .from(COMPANY_MERGE_MEMBER_DECISIONS)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(caseId))
                .fetchSet(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID)
                .filterNotNull()
                .toSet()
        notifications.insert(AccountNotificationInsertCommand(accountIds, type, caseId, now))
    }

    /** 검토 요청 전 만료도 놓치지 않도록 닫기 직전 회사의 활성 구성원을 대상으로 알린다. */
    fun notifyActiveCompanyMembers(
        companyId: Long,
        caseId: Long,
        type: AccountNotificationType,
        now: OffsetDateTime,
    ) {
        val accountIds =
            dsl
                .select(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
                .from(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .fetchSet(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
                .filterNotNull()
                .toSet()
        notifications.insert(AccountNotificationInsertCommand(accountIds, type, caseId, now))
    }

    fun notifyReviewers(
        caseId: Long,
        verifiedCompanyId: Long,
        type: AccountNotificationType,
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
                .toSet()
        notifications.insert(AccountNotificationInsertCommand(accountIds, type, caseId, now))
    }
}
