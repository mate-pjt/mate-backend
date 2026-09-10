package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipinvitation

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import org.jooq.Condition

/**
 * 회사 안에서 지정한 계정 또는 정규화 이메일로 수신자를 찾는 동일 SQL 범위를 읽기와 초대 취소에 제공한다.
 * 대기 상태 조건은 이 범위를 사용하는 조회·변경이 소유한다.
 * @param companyId 초대를 보낸 회사 ID
 * @param accountIds 이전이 승인된 수신자 계정 ID
 * @param normalizedEmails 같은 수신자 계정의 저장된 정규화 이메일
 * @return 계정 또는 이메일이 일치하는 회사 초대 범위. 두 집합이 비어 있으면 어떤 초대도 선택하지 않는다
 */
internal fun invitationRecipientsScope(
    companyId: Long,
    accountIds: Set<Long>,
    normalizedEmails: Set<String>,
): Condition =
    COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(companyId).and(
        COMPANY_MEMBERSHIP_INVITATIONS.INVITED_ACCOUNT_ID
            .`in`(accountIds)
            .or(COMPANY_MEMBERSHIP_INVITATIONS.INVITED_EMAIL.`in`(normalizedEmails)),
    )
