package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershiprequest

import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewPageReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest.CompanyMembershipRequestReviewReadModel
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_SOCIAL_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository

/** 회사 승인 화면에 필요한 신청자·Google 확인 이메일·신청값만 안정적인 PENDING page로 읽는다. */
@Repository
class CompanyMembershipRequestReviewQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipRequestReviewQueryPort {
    private val requestedPosition = COMPANY_POSITIONS.`as`("review_requested_position")

    override fun findPendingPage(query: CompanyMembershipRequestReviewPageReadQuery): CompanyMembershipRequestReviewPageReadModel {
        val condition = pendingCondition(query.companyId)
        val content =
            selectBase()
                .where(condition)
                .orderBy(COMPANY_MEMBERSHIP_REQUESTS.CREATED_AT.asc(), COMPANY_MEMBERSHIP_REQUESTS.ID.asc())
                .limit(query.size)
                .offset(query.offset)
                .fetch(::toReadModel)
        val total =
            dsl
                .selectCount()
                .from(COMPANY_MEMBERSHIP_REQUESTS)
                .where(condition)
                .fetchOne(0, Long::class.java) ?: 0L
        return CompanyMembershipRequestReviewPageReadModel(content, total)
    }

    override fun findPendingDetail(
        companyId: Long,
        requestId: Long,
    ): CompanyMembershipRequestReviewReadModel? =
        selectBase()
            .where(pendingCondition(companyId))
            .and(COMPANY_MEMBERSHIP_REQUESTS.ID.eq(requestId))
            .fetchOne(::toReadModel)

    private fun pendingCondition(companyId: Long): Condition =
        COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID
            .eq(companyId)
            .and(COMPANY_MEMBERSHIP_REQUESTS.STATUS.eq(CompanyMembershipRequestStatus.PENDING.name))

    private fun selectBase() =
        dsl
            .select(
                COMPANY_MEMBERSHIP_REQUESTS.asterisk(),
                ACCOUNTS.NAME,
                ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL,
                COMPANIES.COMPANY_NAME,
                COMPANIES.BUSINESS_NUMBER,
                COMPANIES.BASE_ADDRESS,
                COMPANIES.VERIFICATION_STATUS,
                requestedPosition.NAME,
            ).from(COMPANY_MEMBERSHIP_REQUESTS)
            .join(ACCOUNTS)
            .on(ACCOUNTS.ID.eq(COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID))
            .join(COMPANIES)
            .on(COMPANIES.ID.eq(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID))
            .leftJoin(ACCOUNT_SOCIAL_IDENTITIES)
            .on(ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID.eq(COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID))
            .and(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER.eq(SocialAuthProvider.GOOGLE.name))
            .leftJoin(requestedPosition)
            .on(requestedPosition.ID.eq(COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_POSITION_ID))
            .and(requestedPosition.COMPANY_ID.eq(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID))

    private fun toReadModel(record: Record): CompanyMembershipRequestReviewReadModel =
        try {
            CompanyMembershipRequestReviewReadModel(
                request =
                    CompanyMembershipRequestRecord(
                        id = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.ID]),
                        accountId = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.ACCOUNT_ID]),
                        companyId = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID]),
                        companyName = requireNotNull(record[COMPANIES.COMPANY_NAME]),
                        businessNumber = requireNotNull(record[COMPANIES.BUSINESS_NUMBER]),
                        baseAddress = record[COMPANIES.BASE_ADDRESS],
                        verificationStatus =
                            CompanyVerificationStatus.valueOf(requireNotNull(record[COMPANIES.VERIFICATION_STATUS])),
                        requestedRepresentative = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_REPRESENTATIVE]),
                        requestedPositionId = record[COMPANY_MEMBERSHIP_REQUESTS.REQUESTED_POSITION_ID],
                        requestedPositionName = record[requestedPosition.NAME],
                        proposedPositionName = record[COMPANY_MEMBERSHIP_REQUESTS.PROPOSED_POSITION_NAME],
                        message = record[COMPANY_MEMBERSHIP_REQUESTS.MESSAGE],
                        status = CompanyMembershipRequestStatus.valueOf(requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.STATUS])),
                        version = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.VERSION]),
                        rejectionReason = null,
                        decidedByAccountId = null,
                        decisionAt = null,
                        appliedRepresentative = null,
                        appliedPositionId = null,
                        appliedPositionName = null,
                        appliedMembershipId = null,
                        appliedPermissions = emptySet(),
                        createdAt = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.CREATED_AT]),
                        updatedAt = requireNotNull(record[COMPANY_MEMBERSHIP_REQUESTS.UPDATED_AT]),
                        completedAt = null,
                    ),
                applicantName = record[ACCOUNTS.NAME],
                googleVerifiedEmail = record[ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL]?.let(Email::of),
            )
        } catch (exception: Exception) {
            val failure = MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "저장된 회사 소속 신청 검토 정보가 계약과 일치하지 않습니다.")
            failure.initCause(exception)
            throw failure
        }
}
