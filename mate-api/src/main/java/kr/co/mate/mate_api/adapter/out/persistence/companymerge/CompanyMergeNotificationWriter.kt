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

/** 기존 알림 저장소에 사건별 사용자 알림을 보내며 반복 가능한 거절·이의는 저장 revision으로 구분한다. */
@Component
class CompanyMergeNotificationWriter(
    private val dsl: DSLContext,
    private val notifications: AccountNotificationPort,
) {
    /**
     * source snapshot 구성원에게 저장된 사건을 알린다.
     * @param caseId 화면 진입과 알림 원인으로 사용할 사건 ID
     * @param type 저장된 사건의 알림 종류
     * @param now 사건 확정 시각
     * @param eventRevision 반복 가능한 거절·이의의 저장 revision, null이면 기존 case 단위 중복 제거
     */
    fun notifySourceMembers(
        caseId: Long,
        type: AccountNotificationType,
        now: OffsetDateTime,
        eventRevision: Long? = null,
    ) {
        val accountIds =
            dsl
                .select(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID)
                .from(COMPANY_MERGE_MEMBER_DECISIONS)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(caseId))
                .fetchSet(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID)
                .filterNotNull()
                .toSet()
        notifications.insert(
            AccountNotificationInsertCommand(accountIds, type, caseId, now, deduplicationKey = eventKey(type, caseId, eventRevision)),
        )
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

    /**
     * 현재 target 검토 권한 보유자에게 저장된 사건을 알린다.
     * @param caseId 화면 진입과 알림 원인으로 사용할 사건 ID
     * @param verifiedCompanyId 검토할 인증 회사 ID
     * @param type 저장된 사건의 알림 종류
     * @param now 사건 확정 시각
     * @param eventRevision 반복 가능한 거절·이의의 저장 revision, null이면 기존 case 단위 중복 제거
     */
    fun notifyReviewers(
        caseId: Long,
        verifiedCompanyId: Long,
        type: AccountNotificationType,
        now: OffsetDateTime,
        eventRevision: Long? = null,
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
        notifications.insert(
            AccountNotificationInsertCommand(accountIds, type, caseId, now, deduplicationKey = eventKey(type, caseId, eventRevision)),
        )
    }

    /** 반복 가능한 사건은 revision별로 구분하고 기존 한 번짜리 알림 key는 보존한다. */
    private fun eventKey(
        type: AccountNotificationType,
        caseId: Long,
        eventRevision: Long?,
    ): String = "${type.name}:$caseId" + (eventRevision?.let { ":revision:$it" } ?: "")
}
