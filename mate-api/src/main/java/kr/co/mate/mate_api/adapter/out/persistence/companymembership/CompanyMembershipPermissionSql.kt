package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import org.jooq.Condition
import org.jooq.Field
import org.jooq.impl.DSL

/** 원자적 persistence query 안에서 재사용하는 ACTIVE membership leaf predicate다. */
internal object CompanyMembershipPermissionSql {
    fun exists(
        companyId: Field<Long?>,
        accountId: Long,
        permission: CompanyPermission,
    ): Condition {
        val membership = COMPANY_MEMBERSHIPS.`as`("permission_membership")
        val membershipPermission = COMPANY_MEMBERSHIP_PERMISSIONS.`as`("permission_leaf")
        return DSL.exists(
            DSL
                .selectOne()
                .from(membership)
                .join(membershipPermission)
                .on(membershipPermission.MEMBERSHIP_ID.eq(membership.ID))
                .where(membership.COMPANY_ID.eq(companyId))
                .and(membership.ACCOUNT_ID.eq(DSL.value(accountId)))
                .and(membership.STATUS.eq(DSL.value(ACTIVE_MEMBERSHIP_STATUS)))
                .and(membershipPermission.PERMISSION_CODE.eq(DSL.value(permission.name))),
        )
    }

    /** `d` alias를 쓰는 document raw SQL에서 account와 permission code를 bind한다. */
    val RAW_DOCUMENT_EXISTS =
        """
        EXISTS (
          SELECT 1
          FROM company_memberships permission_membership
          JOIN company_membership_permissions permission_leaf
            ON permission_leaf.membership_id = permission_membership.id
          WHERE permission_membership.company_id = d.company_id
            AND permission_membership.account_id = ?
            AND permission_membership.status = 'ACTIVE'
            AND permission_leaf.permission_code = ?
        )
        """.trimIndent()

    private const val ACTIVE_MEMBERSHIP_STATUS = "ACTIVE"
}
