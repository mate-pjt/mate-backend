package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import java.time.OffsetDateTime

/**
 * 호출자가 회사 잠금으로 소속·초대 변경을 직렬화한 뒤, 종료·이전할 소유 행의 실제 저장 시각을 읽는다.
 * 추가 행 잠금을 잡지 않아 기존 company→case→하위 행 순서를 바꾸지 않는다.
 * @receiver 호출자가 회사 잠금을 보유하는 활성 transaction
 * @param companyIds 이전·종료 작업에 포함된 회사 ID. 인증 회사와 원본 회사를 필요한 범위에서 전달한다
 * @param requestedAt 사건 및 이미 잠근 결정 행의 하한을 반영한 요청 시각
 * @param membershipScope 실제 이전·종료하는 소속 범위. 기본값은 전달된 회사의 활성 소속이다
 * @param invitationScope 실제 취소하는 초대 범위. 기본값은 전달된 회사의 대기 초대다
 * @param identityScope 실제 변경하는 사업자번호 연결 범위. 불변이면 거짓 조건을 전달한다
 * @return 회사·활성 소속·대기 초대·사업자번호 연결보다 과거가 아닌 저장 시각. 미래 기한은 제외한다
 */
internal fun DSLContext.mergeOwnedWriteTime(
    companyIds: Collection<Long>,
    requestedAt: OffsetDateTime,
    membershipScope: Condition = COMPANY_MEMBERSHIPS.COMPANY_ID.`in`(companyIds),
    invitationScope: Condition = COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.`in`(companyIds),
    identityScope: Condition =
        BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID
            .`in`(companyIds)
            .or(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.`in`(companyIds)),
): OffsetDateTime {
    val company =
        select(DSL.max(COMPANIES.CREATED_AT), DSL.max(COMPANIES.UPDATED_AT))
            .from(COMPANIES)
            .where(COMPANIES.ID.`in`(companyIds))
            .fetchOne()!!
    val member =
        select(DSL.max(COMPANY_MEMBERSHIPS.CREATED_AT), DSL.max(COMPANY_MEMBERSHIPS.UPDATED_AT), DSL.max(COMPANY_MEMBERSHIPS.JOINED_AT))
            .from(COMPANY_MEMBERSHIPS)
            .where(membershipScope)
            .and(COMPANY_MEMBERSHIPS.STATUS.eq("ACTIVE"))
            .fetchOne()!!
    val invitation =
        select(DSL.max(COMPANY_MEMBERSHIP_INVITATIONS.CREATED_AT), DSL.max(COMPANY_MEMBERSHIP_INVITATIONS.UPDATED_AT))
            .from(COMPANY_MEMBERSHIP_INVITATIONS)
            .where(invitationScope)
            .and(COMPANY_MEMBERSHIP_INVITATIONS.STATUS.eq("PENDING"))
            .fetchOne()!!
    val identity =
        select(DSL.max(BUSINESS_IDENTITIES.CREATED_AT), DSL.max(BUSINESS_IDENTITIES.UPDATED_AT))
            .from(BUSINESS_IDENTITIES)
            .where(identityScope)
            .fetchOne()!!
    return CompanyMergeWriteTime.resolve(
        requestedAt,
        company.value1(),
        company.value2(),
        member.value1(),
        member.value2(),
        member.value3(),
        invitation.value1(),
        invitation.value2(),
        identity.value1(),
        identity.value2(),
    )
}
