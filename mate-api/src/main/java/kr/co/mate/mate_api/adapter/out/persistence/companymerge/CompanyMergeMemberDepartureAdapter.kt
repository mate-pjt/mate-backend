package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDeparturePort
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 떠나는 구성원의 결정안과 추가 권한을 지우고 같은 트랜잭션에서 검토 버전을 올린다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class CompanyMergeMemberDepartureAdapter(
    private val dsl: DSLContext,
) : CompanyMergeMemberDeparturePort {
    override fun removeFromMemberReview(
        membershipId: Long,
        now: OffsetDateTime,
    ) {
        val cases = COMPANY_MERGE_CASES
        val decisions = COMPANY_MERGE_MEMBER_DECISIONS
        val extras = COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS
        val case =
            dsl
                .select(cases.asterisk())
                .from(cases)
                .join(decisions)
                .on(decisions.CASE_ID.eq(cases.ID))
                .where(decisions.SOURCE_MEMBERSHIP_ID.eq(membershipId))
                .and(cases.TYPE.eq(CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name))
                .and(cases.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .forUpdate()
                .of(cases)
                .fetchOneInto(cases) ?: return
        dsl
            .deleteFrom(extras)
            .where(extras.CASE_ID.eq(case.id))
            .and(extras.SOURCE_MEMBERSHIP_ID.eq(membershipId))
            .execute()
        dsl
            .deleteFrom(decisions)
            .where(decisions.CASE_ID.eq(case.id))
            .and(decisions.SOURCE_MEMBERSHIP_ID.eq(membershipId))
            .execute()
        dsl
            .update(cases)
            .set(cases.REVISION, requireNotNull(case.revision) + 1L)
            .set(cases.UPDATED_AT, case.writeTime(now))
            .where(cases.ID.eq(case.id))
            .execute()
    }
}
