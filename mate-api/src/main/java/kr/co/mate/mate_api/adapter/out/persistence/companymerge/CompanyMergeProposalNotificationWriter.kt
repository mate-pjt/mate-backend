package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.adapter.out.persistence.notification.AccountNotificationPersistenceAdapter
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationInsertCommand
import kr.co.mate.mate_api.application.port.out.notification.AccountNotificationPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.global.config.TimeConfig
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** 실제 권한 보유 수신자와 제안 시점의 문구를 기존 알림 저장·dedup·realtime 경로에 전달한다. */
@Component
class CompanyMergeProposalNotificationWriter {
    // 저장 시각의 offset과 무관하게 공용 한국 시간대에서 사용자가 읽을 수 있는 분 단위 마감을 표시한다.
    private val responseDeadlineFormatter =
        DateTimeFormatter.ofPattern("uuuu년 M월 d일 HH:mm '(한국 시간)'").withZone(TimeConfig.ZONE_SEOUL)

    /**
     * source의 현재 합치기 신청 권한 보유자에게 기한과 자동 검토 의미를 알린다.
     *
     * @param tx 제안 행을 저장한 동일 transaction이며 rollback 시 알림도 사라진다.
     * @param caseId 알림의 원인 case ID이자 중복 제거 단위
     * @param sourceCompanyId 응답할 미인증 회사 ID
     * @param responseDueAt 최초 제안에서 확정한 응답 마감 시각
     * @param now 제안과 알림의 동일한 사건 시각
     */
    fun notifySource(
        tx: DSLContext,
        caseId: Long,
        sourceCompanyId: Long,
        responseDueAt: OffsetDateTime,
        now: OffsetDateTime,
        roundId: Long? = null,
    ) {
        val responseDeadlineLabel = responseDeadlineFormatter.format(responseDueAt)
        insert(
            tx,
            AccountNotificationInsertCommand(
                accountIds = recipients(tx, sourceCompanyId, CompanyPermission.COMPANY_MERGE_REQUEST),
                type = AccountNotificationType.COMPANY_MERGE_PROPOSAL_RECEIVED,
                deduplicationKey = "COMPANY_MERGE_PROPOSAL_RECEIVED:$caseId" + (roundId?.let { ":round:$it" } ?: ""),
                resourceId = caseId,
                createdAt = now,
                titleSnapshot = "회사 합치기 제안이 도착했습니다",
                bodySnapshot =
                    "$responseDeadlineLabel 전까지 수락하거나 거절할 수 있습니다. " +
                        "이 기한까지 응답하지 않으면 검토만 자동으로 시작되며, 재발송으로 기한이 연장되지 않습니다. 가입이나 자료 이전은 자동으로 진행되지 않습니다.",
                actionPathSnapshot = "/my/company-merge/$caseId?companyId=$sourceCompanyId",
            ),
        )
    }

    /**
     * source 응답이나 자동 개시 사실을 target의 현재 검토 권한 보유자에게 알린다.
     *
     * @param tx case를 변경한 동일 transaction
     * @param caseId 알림 원인 case ID
     * @param verifiedCompanyId 결과를 검토할 인증 회사 ID
     * @param type 검토 개시 또는 source의 제안 거절 사건
     * @param now 사건이 저장되는 서버 시각
     * @throws IllegalArgumentException 검토 개시·제안 거절 이외의 알림 종류를 전달하면 실패한다.
     */
    fun notifyTarget(
        tx: DSLContext,
        caseId: Long,
        verifiedCompanyId: Long,
        type: AccountNotificationType,
        now: OffsetDateTime,
    ) {
        require(
            type == AccountNotificationType.COMPANY_MERGE_REVIEW_OPENED || type == AccountNotificationType.COMPANY_MERGE_PROPOSAL_DECLINED,
        )
        val opened = type == AccountNotificationType.COMPANY_MERGE_REVIEW_OPENED
        insert(
            tx,
            AccountNotificationInsertCommand(
                accountIds = recipients(tx, verifiedCompanyId, CompanyPermission.COMPANY_MERGE_REVIEW),
                type = type,
                resourceId = caseId,
                createdAt = now,
                titleSnapshot = if (opened) "회사 합치기 검토를 시작할 수 있습니다" else "회사 합치기 제안이 거절되었습니다",
                bodySnapshot =
                    if (opened) {
                        "구성원과 자료를 검토하고 최종 결정을 내려 주세요. 가입과 자료 이전은 아직 반영되지 않았습니다."
                    } else {
                        "기존 회사가 제안을 거절했습니다. 이의제기와 처리 상태는 합치기 화면에서 확인할 수 있습니다."
                    },
                actionPathSnapshot = "/my/company-merge/$caseId?companyId=$verifiedCompanyId",
            ),
        )
    }

    /** 등록의 수동 jOOQ transaction에서도 같은 connection을 쓰도록 공용 알림 adapter에 해당 tx를 연결한다. */
    private fun insert(
        tx: DSLContext,
        command: AccountNotificationInsertCommand,
    ) {
        val notifications: AccountNotificationPort = AccountNotificationPersistenceAdapter(tx)
        notifications.insert(command)
    }

    /** snapshot 구성원 전체가 아닌 현재 활성 소속과 사건 처리 leaf가 함께 있는 계정만 반환한다. */
    private fun recipients(
        tx: DSLContext,
        companyId: Long,
        permission: CompanyPermission,
    ): Set<Long> =
        tx
            .selectDistinct(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
            .from(COMPANY_MEMBERSHIPS)
            .join(COMPANY_MEMBERSHIP_PERMISSIONS)
            .on(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq("ACTIVE"))
            .and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(permission.name))
            .fetchSet(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
            .filterNotNull()
            .toSet()
}
