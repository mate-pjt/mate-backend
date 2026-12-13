package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPermissionSql
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 기존 미인증 회사의 소속과 문서관리 권한을 확인하고 공식 인증값만 반영한다. */
@Component
class UnverifiedCompanyVerificationWriter {
    /**
     * 미인증 회사를 잠근 뒤 신청자의 활성 소속과 문서관리 권한을 다시 확인한다.
     *
     * @param tx 사업자번호를 잠근 등록 트랜잭션
     * @param companyId 인증을 받으려는 기존 회사
     * @param accountId 인증을 요청한 회원
     * @param businessNumber 증명서에서 확인한 회사의 사업자번호
     * @return 인증에 사용할 소속 정보 또는 회사 상태 충돌, 소속 없음, 문서관리 권한 부족 중 하나
     */
    fun lock(
        tx: DSLContext,
        companyId: Long,
        accountId: Long,
        businessNumber: BusinessNumber,
    ): ExistingUnverifiedCompanyLockResult {
        // identity가 가리키는 미인증 회사와 요청자의 ACTIVE 소속을 먼저 잠근다.
        val company =
            tx
                .select(COMPANIES.ID)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.BUSINESS_NUMBER.eq(businessNumber.value))
                .and(COMPANIES.VERIFICATION_STATUS.eq(UNVERIFIED))
                .and(COMPANIES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
                ?: return ExistingUnverifiedCompanyLockResult.StateConflict
        val membership =
            tx
                .selectFrom(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .forUpdate()
                .fetchOne()
                ?: return ExistingUnverifiedCompanyLockResult.MembershipMissing

        // 기존 문서 API와 같은 권한 판정식을 사용해 문서관리 leaf를 다시 확인한다.
        val authorized =
            tx.fetchExists(
                tx
                    .selectOne()
                    .from(COMPANIES)
                    .where(COMPANIES.ID.eq(company[COMPANIES.ID]))
                    .and(
                        CompanyMembershipPermissionSql.exists(
                            COMPANIES.ID,
                            accountId,
                            CompanyPermission.COMPANY_VERIFICATION_DOCUMENT_MANAGE,
                        ),
                    ),
            )
        if (!authorized) return ExistingUnverifiedCompanyLockResult.PermissionDenied

        val membershipId = requireNotNull(membership.id) { "잠근 회사 소속 ID가 없습니다." }
        val position =
            tx
                .selectFrom(COMPANY_POSITIONS)
                .where(COMPANY_POSITIONS.ID.eq(membership.positionId))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
                .forUpdate()
                .fetchOne()
                ?: return ExistingUnverifiedCompanyLockResult.StateConflict
        val permissions =
            CompanyPermissionSet.fromCodes(
                tx
                    .select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                    .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(membershipId))
                    .orderBy(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .fetch(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .filterNotNull(),
            )
        return ExistingUnverifiedCompanyLockResult.Ready(
            ExistingUnverifiedCompany(
                companyId = companyId,
                membershipId = membershipId,
                positionId = requireNotNull(position.id) { "잠근 회사 직급 ID가 없습니다." },
                positionName = requireNotNull(position.name) { "잠근 회사 직급 이름이 없습니다." },
                representative = position.type == CompanyPositionType.REPRESENTATIVE.name,
                permissions = permissions,
            ),
        )
    }

    /** 회사 식별자는 유지하고 공식 인증값과 이번에 사용자가 확인한 회사 표시값을 함께 갱신한다. */
    fun verify(
        tx: DSLContext,
        companyId: Long,
        businessNumber: BusinessNumber,
        representativeName: String,
        openingDate: LocalDate,
        confirmedProfile: CompanyRegistrationConfirmedProfile,
        regionId: Long?,
        preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
        versionId: UUID,
        verifiedAt: OffsetDateTime,
    ): Boolean =
        tx
            .update(COMPANIES)
            .set(COMPANIES.REPRESENTATIVE_NAME, representativeName)
            .set(COMPANIES.OPENING_DATE, openingDate)
            .set(COMPANIES.COMPANY_NAME, confirmedProfile.companyName)
            .set(COMPANIES.BASE_ADDRESS, confirmedProfile.baseAddress)
            .set(COMPANIES.DETAIL_ADDRESS, confirmedProfile.detailAddress)
            .set(COMPANIES.REGION_ID, regionId)
            .set(COMPANIES.PHONE, confirmedProfile.telephoneNumber)
            .set(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE, preferredBidNoticeAmountRange?.name)
            .set(COMPANIES.VERIFICATION_STATUS, VERIFIED)
            .set(COMPANIES.VERIFIED_AT, verifiedAt)
            .set(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID, versionId)
            .setNull(COMPANIES.VERIFICATION_EVIDENCE_PURGED_AT)
            .set(COMPANIES.UPDATED_AT, verifiedAt)
            .where(COMPANIES.ID.eq(companyId))
            .and(COMPANIES.BUSINESS_NUMBER.eq(businessNumber.value))
            .and(COMPANIES.VERIFICATION_STATUS.eq(UNVERIFIED))
            .and(COMPANIES.DELETED_AT.isNull)
            .execute() == 1

    private companion object {
        const val UNVERIFIED = "UNVERIFIED"
        const val VERIFIED = "VERIFIED"
    }
}

sealed interface ExistingUnverifiedCompanyLockResult {
    data class Ready(
        val company: ExistingUnverifiedCompany,
    ) : ExistingUnverifiedCompanyLockResult

    data object MembershipMissing : ExistingUnverifiedCompanyLockResult

    data object PermissionDenied : ExistingUnverifiedCompanyLockResult

    data object StateConflict : ExistingUnverifiedCompanyLockResult
}

data class ExistingUnverifiedCompany(
    val companyId: Long,
    val membershipId: Long,
    val positionId: Long,
    val positionName: String,
    val representative: Boolean,
    val permissions: CompanyPermissionSet,
)
