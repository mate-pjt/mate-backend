package kr.co.mate.mate_api.support.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.springframework.jdbc.core.JdbcTemplate
import java.time.OffsetDateTime

fun JdbcTemplate.insertCompanyMembershipFixture(
    accountId: Long,
    companyId: Long,
    permissionPreset: String,
    status: String,
    now: OffsetDateTime,
    endedByAccountId: Long? = null,
    permissions: Collection<CompanyPermission> = presetPermissions(permissionPreset),
): Long {
    val positionId = findOrCreateFixturePosition(companyId)
    val endedAt = now.takeUnless { status == "ACTIVE" }
    val membershipId =
        requireNotNull(
            queryForObject(
                """
                INSERT INTO company_memberships
                    (account_id, company_id, position_id, version, status,
                     joined_at, ended_at, ended_by_account_id, created_at, updated_at)
                VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                accountId,
                companyId,
                positionId,
                status,
                now,
                endedAt,
                endedByAccountId.takeUnless { status == "ACTIVE" },
                now,
                now,
            ),
        )
    permissions.forEach { permission ->
        update(
            """
            INSERT INTO company_membership_permissions (membership_id, permission_code, created_at)
            VALUES (?, ?, ?)
            """.trimIndent(),
            membershipId,
            permission.name,
            now,
        )
    }
    return membershipId
}

private fun JdbcTemplate.findOrCreateFixturePosition(companyId: Long): Long {
    val existing =
        query(
            """
            SELECT id FROM company_positions
            WHERE company_id = ? AND type = 'CUSTOM' AND name = '테스트 직급' AND deleted_at IS NULL
            """.trimIndent(),
            { result, _ -> result.getLong("id") },
            companyId,
        ).singleOrNull()
    if (existing != null) return existing
    return requireNotNull(
        queryForObject(
            """
            INSERT INTO company_positions (company_id, type, name, created_at, updated_at)
            VALUES (?, 'CUSTOM', '테스트 직급', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            companyId,
        ),
    )
}

private fun presetPermissions(permissionPreset: String): Set<CompanyPermission> =
    CompanyPermissionPresetRegistry
        .permissionsFor(
            when (permissionPreset) {
                "ADMIN" -> CompanyPermissionPreset.ADMIN
                "AGENT" -> CompanyPermissionPreset.AGENT
                "VIEWER" -> CompanyPermissionPreset.VIEWER
                else -> error("지원하지 않는 fixture permission preset: $permissionPreset")
            },
        ).toSet()
