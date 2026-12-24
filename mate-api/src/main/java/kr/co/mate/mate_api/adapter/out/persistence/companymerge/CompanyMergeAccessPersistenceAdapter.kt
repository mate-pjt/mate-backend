package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeAccessQueryPort
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAccessState
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** 진행 중인 회사 충돌 행으로 변경 권한과 기존 초대 수락 정지를 판정하는 jOOQ adapter다. */
@Repository
class CompanyMergeAccessPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMergeAccessQueryPort {
    /** 검토 대상 회사가 아니면 정상, 대상이면 최초 인증자와 기존 구성원을 구분한다. */
    override fun findAccessState(
        accountId: Long,
        companyId: Long,
    ): CompanyMergeAccessState {
        val initiatorAccountId =
            dsl
                .select(COMPANY_MERGE_CASES.INITIATED_BY_ACCOUNT_ID)
                .from(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(companyId))
                .and(
                    COMPANY_MERGE_CASES.STATUS.`in`(
                        CompanyMergeCaseStatus.REVIEW_PENDING.name,
                        CompanyMergeCaseStatus.REJECTED.name,
                        CompanyMergeCaseStatus.APPEAL_SUBMITTED.name,
                    ),
                ).fetchOne(COMPANY_MERGE_CASES.INITIATED_BY_ACCOUNT_ID)
                ?: return CompanyMergeAccessState.NORMAL
        return if (initiatorAccountId == accountId) {
            CompanyMergeAccessState.INITIATOR
        } else {
            CompanyMergeAccessState.READ_ONLY_MEMBER
        }
    }

    /** 같은 회사의 구성원 검토가 진행 중이고 이 계정이 최초 인증자가 아닌지 확인한다. */
    override fun canLeaveDuringMemberReview(
        accountId: Long,
        companyId: Long,
    ): Boolean =
        dsl.fetchExists(
            COMPANY_MERGE_CASES,
            COMPANY_MERGE_CASES.SOURCE_COMPANY_ID
                .eq(companyId)
                .and(COMPANY_MERGE_CASES.TYPE.eq(CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name))
                .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .and(COMPANY_MERGE_CASES.INITIATED_BY_ACCOUNT_ID.ne(accountId)),
        )

    /** 진행 중인 검토의 대상 회사인지 존재 여부만 조회하며 초대 원문은 읽지 않는다. */
    override fun isInvitationAcceptanceBlocked(companyId: Long): Boolean =
        dsl.fetchExists(
            dsl
                .selectOne()
                .from(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(companyId))
                .and(
                    COMPANY_MERGE_CASES.STATUS.`in`(
                        CompanyMergeCaseStatus.REVIEW_PENDING.name,
                        CompanyMergeCaseStatus.REJECTED.name,
                        CompanyMergeCaseStatus.APPEAL_SUBMITTED.name,
                    ),
                ),
        )
}
