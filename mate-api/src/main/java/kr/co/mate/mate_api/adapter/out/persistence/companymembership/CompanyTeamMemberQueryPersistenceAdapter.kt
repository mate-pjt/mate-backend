package kr.co.mate.mate_api.adapter.out.persistence.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPermissionRecipientQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyTeamMemberReadModel
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_SOCIAL_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** 팀 목록에 필요한 연락용 profile·직급·권한·마지막 Google 인증 시각을 한 번의 page query로 읽는다. */
@Repository
class CompanyTeamMemberQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyTeamMemberQueryPort,
    CompanyPermissionRecipientQueryPort {
    private val permissionCodes =
        DSL
            .multiset(
                DSL
                    .select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                    .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                    .orderBy(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE),
            ).convertFrom { rows -> rows.mapNotNull { it.value1() } }

    override fun findPage(query: CompanyTeamMemberPageReadQuery): CompanyTeamMemberPageReadModel {
        val condition =
            COMPANY_MEMBERSHIPS.COMPANY_ID
                .eq(query.companyId)
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
        val total =
            dsl
                .selectCount()
                .from(COMPANY_MEMBERSHIPS)
                .join(ACCOUNTS)
                .on(ACCOUNTS.ID.eq(COMPANY_MEMBERSHIPS.ACCOUNT_ID))
                .and(ACCOUNTS.STATUS.eq(AccountStatus.ACTIVE.name))
                .and(ACCOUNTS.DELETED_AT.isNull)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .where(condition)
                .fetchOne(0, Long::class.java) ?: 0L
        val content =
            dsl
                .select(
                    COMPANY_MEMBERSHIPS.ID,
                    COMPANY_MEMBERSHIPS.ACCOUNT_ID,
                    ACCOUNTS.NAME,
                    ACCOUNTS.EMAIL,
                    ACCOUNTS.PROFILE_IMAGE_URL,
                    ACCOUNTS.BIRTH_DATE,
                    ACCOUNTS.MOBILE_PHONE,
                    COMPANY_POSITIONS.ID,
                    COMPANY_POSITIONS.NAME,
                    COMPANY_POSITIONS.TYPE,
                    permissionCodes,
                    COMPANY_MEMBERSHIPS.JOINED_AT,
                    ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT,
                    COMPANY_MEMBERSHIPS.VERSION,
                ).from(COMPANY_MEMBERSHIPS)
                .join(ACCOUNTS)
                .on(ACCOUNTS.ID.eq(COMPANY_MEMBERSHIPS.ACCOUNT_ID))
                .and(ACCOUNTS.STATUS.eq(AccountStatus.ACTIVE.name))
                .and(ACCOUNTS.DELETED_AT.isNull)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .leftJoin(ACCOUNT_SOCIAL_IDENTITIES)
                .on(ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID.eq(COMPANY_MEMBERSHIPS.ACCOUNT_ID))
                .and(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER.eq(SocialAuthProvider.GOOGLE.name))
                .where(condition)
                .orderBy(COMPANY_MEMBERSHIPS.JOINED_AT.asc(), COMPANY_MEMBERSHIPS.ID.asc())
                .limit(query.size)
                .offset(query.page.toLong() * query.size)
                .fetch(::toReadModel)
        return CompanyTeamMemberPageReadModel(content, total)
    }

    override fun findById(
        companyId: Long,
        membershipId: Long,
    ): CompanyTeamMemberReadModel? =
        dsl
            .select(
                COMPANY_MEMBERSHIPS.ID,
                COMPANY_MEMBERSHIPS.ACCOUNT_ID,
                ACCOUNTS.NAME,
                ACCOUNTS.EMAIL,
                ACCOUNTS.PROFILE_IMAGE_URL,
                ACCOUNTS.BIRTH_DATE,
                ACCOUNTS.MOBILE_PHONE,
                COMPANY_POSITIONS.ID,
                COMPANY_POSITIONS.NAME,
                COMPANY_POSITIONS.TYPE,
                permissionCodes,
                COMPANY_MEMBERSHIPS.JOINED_AT,
                ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT,
                COMPANY_MEMBERSHIPS.VERSION,
            ).from(COMPANY_MEMBERSHIPS)
            .join(ACCOUNTS)
            .on(ACCOUNTS.ID.eq(COMPANY_MEMBERSHIPS.ACCOUNT_ID))
            .and(ACCOUNTS.STATUS.eq(AccountStatus.ACTIVE.name))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .join(COMPANY_POSITIONS)
            .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
            .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
            .leftJoin(ACCOUNT_SOCIAL_IDENTITIES)
            .on(ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID.eq(COMPANY_MEMBERSHIPS.ACCOUNT_ID))
            .and(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER.eq(SocialAuthProvider.GOOGLE.name))
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIPS.ID.eq(membershipId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .fetchOne(::toReadModel)

    override fun findActiveAccountIdsWithPermission(
        companyId: Long,
        permission: CompanyPermission,
    ): Set<Long> =
        dsl
            .select(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
            .from(COMPANY_MEMBERSHIPS)
            .join(ACCOUNTS)
            .on(ACCOUNTS.ID.eq(COMPANY_MEMBERSHIPS.ACCOUNT_ID))
            .join(COMPANY_MEMBERSHIP_PERMISSIONS)
            .on(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
            .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
            .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
            .and(ACCOUNTS.STATUS.eq(AccountStatus.ACTIVE.name))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(permission.name))
            .fetchSet(COMPANY_MEMBERSHIPS.ACCOUNT_ID)
            .filterNotNull()
            .toSet()

    private fun toReadModel(record: Record) =
        CompanyTeamMemberReadModel(
            membershipId = requireNotNull(record[COMPANY_MEMBERSHIPS.ID]),
            accountId = requireNotNull(record[COMPANY_MEMBERSHIPS.ACCOUNT_ID]),
            displayName = record[ACCOUNTS.NAME],
            contactEmail = requireNotNull(record[ACCOUNTS.EMAIL]),
            profileImageUrl = record[ACCOUNTS.PROFILE_IMAGE_URL],
            birthDate = record[ACCOUNTS.BIRTH_DATE],
            mobilePhone = record[ACCOUNTS.MOBILE_PHONE],
            positionId = requireNotNull(record[COMPANY_POSITIONS.ID]),
            positionName = requireNotNull(record[COMPANY_POSITIONS.NAME]),
            positionType = CompanyPositionType.valueOf(requireNotNull(record[COMPANY_POSITIONS.TYPE])),
            permissions = CompanyPermissionSet.fromCodes(requireNotNull(record[permissionCodes])),
            joinedAt = requireNotNull(record[COMPANY_MEMBERSHIPS.JOINED_AT]),
            lastLoginAt = record[ACCOUNT_SOCIAL_IDENTITIES.LAST_AUTHENTICATED_AT],
            version = requireNotNull(record[COMPANY_MEMBERSHIPS.VERSION]),
        )
}
