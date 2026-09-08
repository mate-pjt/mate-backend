package kr.co.mate.mate_api.support.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.membershipchange.CreateCompanyMembershipChangeRequestCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import org.springframework.jdbc.core.JdbcTemplate
import java.time.OffsetDateTime
import java.util.UUID

internal class MembershipChangeContractFixture(
    val jdbc: JdbcTemplate,
) {
    val admin = CompanyPermissionPresetRegistry.adminPermissions
    val agent = CompanyPermissionPresetRegistry.agentPermissions
    val viewer = CompanyPermissionPresetRegistry.viewerPermissions
    val now: OffsetDateTime = OffsetDateTime.parse("2026-09-08T00:00:00Z")

    fun company(): Long =
        id(
            "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','계약 검증 회사',?,'대표자','LEGACY') RETURNING id",
            (
                7000000000L +
                    jdbc.queryForObject("SELECT count(*) FROM companies", Long::class.java)!!
            ).toString(),
        )

    fun member(
        company: Long,
        permissions: Set<CompanyPermission> = admin,
    ): Member {
        val account = id("INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id", "contract-${UUID.randomUUID()}@example.com")
        val membership = jdbc.insertCompanyMembershipFixture(account, company, "ADMIN", "ACTIVE", now, permissions = permissions)
        return Member(
            account,
            membership,
            company,
            jdbc.queryForObject("SELECT position_id FROM company_memberships WHERE id=?", Long::class.java, membership)!!,
        )
    }

    fun position(
        company: Long,
        representative: Boolean = false,
    ): Long =
        id(
            "INSERT INTO company_positions(company_id,type,name) VALUES (?,?,?) RETURNING id",
            company,
            if (representative) "REPRESENTATIVE" else "CUSTOM",
            if (representative) "대표자" else "직급-${UUID.randomUUID().toString().take(8)}",
        )

    fun proposal(
        actor: Member,
        target: Member,
        position: Long? = null,
        permissions: Set<CompanyPermission>? = null,
        key: UUID = UUID.randomUUID(),
        version: Long = 1,
    ): CreateCompanyMembershipChangeRequestCommand =
        CreateCompanyMembershipChangeRequestCommand(
            actor.account,
            target.membership,
            version,
            key,
            when {
                position !=
                    null &&
                    permissions != null -> CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS
                position != null -> CompanyMembershipChangeKind.POSITION
                permissions !=
                    null -> CompanyMembershipChangeKind.PERMISSIONS
                else -> CompanyMembershipChangeKind.REMOVE
            },
            position,
            permissions?.map { it.name },
        )

    fun snapshot(member: Member): Map<String, Any?> =
        jdbc.queryForMap("SELECT position_id,version,status,updated_at FROM company_memberships WHERE id=?", member.membership)

    fun count(table: String): Long = jdbc.queryForObject("SELECT count(*) FROM $table", Long::class.java)!!

    private fun id(
        sql: String,
        vararg values: Any,
    ): Long = jdbc.queryForObject(sql, Long::class.java, *values)!!

    data class Member(
        val account: Long,
        val membership: Long,
        val company: Long,
        val position: Long,
    )
}
