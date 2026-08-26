package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 외부 인증자가 기존 미인증 회사를 이어 쓸 때 검토를 수행할 ADMIN 소속을 추가한다. */
@Component
class ExistingCompanyAdminMembershipWriter {
    /** 기존 대표자 직급을 재사용하고 custom 직급은 회사 안에서 이름으로 재사용하거나 생성한다. */
    fun insert(
        tx: DSLContext,
        accountId: Long,
        companyId: Long,
        positionSelection: CompanyRegistrationPositionSelection,
        now: OffsetDateTime,
    ): InitialCompanyAdminMembership {
        val position = tx.resolvePosition(companyId, positionSelection, now)
        val membershipId =
            tx
                .insertInto(COMPANY_MEMBERSHIPS)
                .set(COMPANY_MEMBERSHIPS.ACCOUNT_ID, accountId)
                .set(COMPANY_MEMBERSHIPS.COMPANY_ID, companyId)
                .set(COMPANY_MEMBERSHIPS.POSITION_ID, position.id)
                .set(COMPANY_MEMBERSHIPS.VERSION, 1L)
                .set(COMPANY_MEMBERSHIPS.STATUS, CompanyMembershipStatus.ACTIVE.name)
                .set(COMPANY_MEMBERSHIPS.JOINED_AT, now)
                .set(COMPANY_MEMBERSHIPS.CREATED_AT, now)
                .set(COMPANY_MEMBERSHIPS.UPDATED_AT, now)
                .returning(COMPANY_MEMBERSHIPS.ID)
                .fetchOne(COMPANY_MEMBERSHIPS.ID)
                ?: persistenceError("기존 회사에 인증 관리자 소속을 만들 수 없습니다.")
        val permissions = CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)
        val permissionValues = permissions.toSet()
        val results =
            tx
                .batch(
                    permissionValues.sortedBy { it.name }.map { permission ->
                        tx
                            .insertInto(COMPANY_MEMBERSHIP_PERMISSIONS)
                            .set(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID, membershipId)
                            .set(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE, permission.name)
                            .set(COMPANY_MEMBERSHIP_PERMISSIONS.CREATED_AT, now)
                    },
                ).execute()
        if (results.size != permissionValues.size || results.any { it != 1 }) {
            persistenceError("인증 관리자 권한을 모두 저장할 수 없습니다.")
        }
        return InitialCompanyAdminMembership(membershipId, position, permissions)
    }

    private fun DSLContext.resolvePosition(
        companyId: Long,
        selection: CompanyRegistrationPositionSelection,
        now: OffsetDateTime,
    ): InitialCompanyPosition {
        if (selection.representative) {
            val representative =
                select(COMPANY_POSITIONS.ID, COMPANY_POSITIONS.NAME)
                    .from(COMPANY_POSITIONS)
                    .where(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
                    .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.REPRESENTATIVE.name))
                    .and(COMPANY_POSITIONS.DELETED_AT.isNull)
                    .fetchOne() ?: persistenceError("기존 회사의 대표자 직급을 찾을 수 없습니다.")
            return InitialCompanyPosition(
                requireNotNull(representative[COMPANY_POSITIONS.ID]),
                requireNotNull(representative[COMPANY_POSITIONS.NAME]),
                true,
            )
        }
        val name = selection.positionName.value
        val existingId =
            select(COMPANY_POSITIONS.ID)
                .from(COMPANY_POSITIONS)
                .where(COMPANY_POSITIONS.COMPANY_ID.eq(companyId))
                .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.CUSTOM.name))
                .and(COMPANY_POSITIONS.NAME.eq(name))
                .and(COMPANY_POSITIONS.DELETED_AT.isNull)
                .fetchOne(COMPANY_POSITIONS.ID)
        val positionId =
            existingId
                ?: insertInto(COMPANY_POSITIONS)
                    .set(COMPANY_POSITIONS.COMPANY_ID, companyId)
                    .set(COMPANY_POSITIONS.TYPE, CompanyPositionType.CUSTOM.name)
                    .set(COMPANY_POSITIONS.NAME, name)
                    .set(COMPANY_POSITIONS.VERSION, 1L)
                    .set(COMPANY_POSITIONS.CREATED_AT, now)
                    .set(COMPANY_POSITIONS.UPDATED_AT, now)
                    .returning(COMPANY_POSITIONS.ID)
                    .fetchOne(COMPANY_POSITIONS.ID)
                ?: persistenceError("인증 관리자 직급을 만들 수 없습니다.")
        return InitialCompanyPosition(positionId, name, false)
    }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
