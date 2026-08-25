package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 새 회사의 대표자 직급과 첫 ADMIN 소속·권한을 같은 DB 작업 안에서 저장한다. */
@Component
class InitialCompanyAdminMembershipWriter {
    fun insert(
        tx: DSLContext,
        accountId: Long,
        companyId: Long,
        positionSelection: CompanyRegistrationPositionSelection,
        now: OffsetDateTime,
    ): InitialCompanyAdminMembership {
        val representativePositionId = tx.insertPosition(companyId, CompanyPositionType.REPRESENTATIVE, "대표자", now)
        val selectedPosition =
            if (positionSelection.representative) {
                InitialCompanyPosition(representativePositionId, "대표자", true)
            } else {
                val name = positionSelection.positionName.value
                InitialCompanyPosition(tx.insertPosition(companyId, CompanyPositionType.CUSTOM, name, now), name, false)
            }
        val membershipId =
            tx
                .insertInto(COMPANY_MEMBERSHIPS)
                .set(COMPANY_MEMBERSHIPS.ACCOUNT_ID, accountId)
                .set(COMPANY_MEMBERSHIPS.COMPANY_ID, companyId)
                .set(COMPANY_MEMBERSHIPS.POSITION_ID, selectedPosition.id)
                .set(COMPANY_MEMBERSHIPS.VERSION, 1L)
                .set(COMPANY_MEMBERSHIPS.STATUS, CompanyMembershipStatus.ACTIVE.name)
                .set(COMPANY_MEMBERSHIPS.JOINED_AT, now)
                .set(COMPANY_MEMBERSHIPS.CREATED_AT, now)
                .set(COMPANY_MEMBERSHIPS.UPDATED_AT, now)
                .returning(COMPANY_MEMBERSHIPS.ID)
                .fetchOne(COMPANY_MEMBERSHIPS.ID)
                ?: persistenceError("최초 ADMIN 소속을 생성할 수 없습니다.")
        val permissionSet =
            CompanyPermissionPresetRegistry
                .permissionsFor(CompanyPermissionPreset.ADMIN)
        val permissions =
            permissionSet
                .toSet()
                .sortedBy { it.name }
        val insertedPermissions =
            tx
                .batch(
                    permissions.map { permission ->
                        tx
                            .insertInto(COMPANY_MEMBERSHIP_PERMISSIONS)
                            .set(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID, membershipId)
                            .set(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE, permission.name)
                            .set(COMPANY_MEMBERSHIP_PERMISSIONS.CREATED_AT, now)
                    },
                ).execute()
        if (insertedPermissions.size != permissions.size || insertedPermissions.any { it != 1 }) {
            persistenceError("최초 ADMIN 권한을 모두 저장할 수 없습니다.")
        }
        return InitialCompanyAdminMembership(membershipId, selectedPosition, permissionSet)
    }

    private fun DSLContext.insertPosition(
        companyId: Long,
        type: CompanyPositionType,
        name: String,
        now: OffsetDateTime,
    ): Long =
        insertInto(COMPANY_POSITIONS)
            .set(COMPANY_POSITIONS.COMPANY_ID, companyId)
            .set(COMPANY_POSITIONS.TYPE, type.name)
            .set(COMPANY_POSITIONS.NAME, name)
            .set(COMPANY_POSITIONS.VERSION, 1L)
            .set(COMPANY_POSITIONS.CREATED_AT, now)
            .set(COMPANY_POSITIONS.UPDATED_AT, now)
            .returning(COMPANY_POSITIONS.ID)
            .fetchOne(COMPANY_POSITIONS.ID)
            ?: persistenceError("최초 회사 직급을 생성할 수 없습니다.")

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class InitialCompanyAdminMembership(
    val membershipId: Long,
    val position: InitialCompanyPosition,
    val permissions: CompanyPermissionSet,
)

data class InitialCompanyPosition(
    val id: Long,
    val name: String,
    val representative: Boolean,
)
