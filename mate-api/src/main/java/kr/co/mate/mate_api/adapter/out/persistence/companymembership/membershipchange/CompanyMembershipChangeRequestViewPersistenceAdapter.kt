package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPageReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPageReadQuery
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestView
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestViewPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeViewer
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestPolicy
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUEST_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** 권한·무효 사유를 SQL에서 계산하고 필터·정렬·count에 같은 식을 적용한다. 조회는 상태를 쓰지 않는다. */
@Repository
class CompanyMembershipChangeRequestViewPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipChangeRequestViewPort {
    private val r = COMPANY_MEMBERSHIP_CHANGE_REQUESTS
    private val p = COMPANY_MEMBERSHIP_CHANGE_REQUEST_PERMISSIONS
    private val target = COMPANY_MEMBERSHIPS.`as`("change_target")
    private val company = COMPANIES.`as`("change_company")
    private val beforePosition = COMPANY_POSITIONS.`as`("change_before_position")
    private val proposedPosition = COMPANY_POSITIONS.`as`("change_proposed_position")
    private val issuer = ACCOUNTS.`as`("change_issuer")
    private val targetAccount = ACCOUNTS.`as`("change_target_account")
    private val currentPermission = COMPANY_MEMBERSHIP_PERMISSIONS.`as`("change_current_permission")
    private val reader = CompanyMembershipChangeRequestRowReader(dsl)
    private val supportedCodes = CompanyPermission.entries.map { it.name }
    private val policy = CompanyMembershipChangeRequestPolicy()

    // 발행자의 사후 권한·상태는 전제 식에서 제외한다. 대상과 고정 제안만 적용 가능성을 결정한다.
    private val unknownSnapshot =
        DSL.exists(
            DSL
                .selectOne()
                .from(p)
                .where(p.REQUEST_ID.eq(r.ID))
                .and(p.SNAPSHOT_KIND.`in`("BEFORE", "PROPOSED"))
                .and(p.PERMISSION_CODE.notIn(supportedCodes)),
        )
    private val permissionsChanged =
        DSL
            .exists(
                DSL
                    .selectOne()
                    .from(currentPermission)
                    .where(currentPermission.MEMBERSHIP_ID.eq(target.ID))
                    .and(
                        DSL.notExists(
                            DSL
                                .selectOne()
                                .from(p)
                                .where(p.REQUEST_ID.eq(r.ID))
                                .and(p.SNAPSHOT_KIND.eq("BEFORE"))
                                .and(p.PERMISSION_CODE.eq(currentPermission.PERMISSION_CODE)),
                        ),
                    ),
            ).or(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(p)
                        .where(p.REQUEST_ID.eq(r.ID))
                        .and(p.SNAPSHOT_KIND.eq("BEFORE"))
                        .and(
                            DSL.notExists(
                                DSL
                                    .selectOne()
                                    .from(currentPermission)
                                    .where(currentPermission.MEMBERSHIP_ID.eq(target.ID))
                                    .and(currentPermission.PERMISSION_CODE.eq(p.PERMISSION_CODE)),
                            ),
                        ),
                ),
            )
    private val invalidation =
        DSL
            .`when`(r.STATUS.ne("PENDING"), r.INVALIDATION_REASON)
            .`when`(
                company.ID.isNull
                    .or(
                        company.DELETED_AT.isNotNull,
                    ).or(target.ID.isNull)
                    .or(targetAccount.ID.isNull)
                    .or(targetAccount.STATUS.ne("ACTIVE"))
                    .or(targetAccount.DELETED_AT.isNotNull),
                "TARGET_UNAVAILABLE",
            ).`when`(target.STATUS.ne("ACTIVE"), "TARGET_ENDED")
            .`when`(unknownSnapshot, "PROPOSED_PERMISSIONS_INVALID")
            .`when`(
                target.ACCOUNT_ID
                    .ne(r.TARGET_ACCOUNT_ID)
                    .or(target.COMPANY_ID.ne(r.COMPANY_ID))
                    .or(target.VERSION.ne(r.EXPECTED_MEMBERSHIP_VERSION))
                    .or(target.POSITION_ID.ne(r.BEFORE_POSITION_ID))
                    .or(beforePosition.ID.isNull)
                    .or(beforePosition.DELETED_AT.isNotNull)
                    .or(beforePosition.VERSION.ne(r.BEFORE_POSITION_VERSION))
                    .or(beforePosition.TYPE.ne(r.BEFORE_POSITION_TYPE))
                    .or(beforePosition.NAME.ne(r.BEFORE_POSITION_NAME))
                    .or(permissionsChanged),
                "TARGET_CHANGED",
            ).`when`(
                r.KIND.ne("REMOVE").and(proposedPosition.ID.isNull.or(proposedPosition.DELETED_AT.isNotNull)),
                "PROPOSED_POSITION_UNAVAILABLE",
            ).`when`(
                r.KIND.ne("REMOVE").and(
                    proposedPosition.VERSION
                        .ne(r.PROPOSED_POSITION_VERSION)
                        .or(proposedPosition.TYPE.ne(r.PROPOSED_POSITION_TYPE))
                        .or(proposedPosition.NAME.ne(r.PROPOSED_POSITION_NAME)),
                ),
                "PROPOSED_POSITION_CHANGED",
            ).`when`(
                r.KIND.ne("REMOVE").and(
                    snapshotContains("PROPOSED", CompanyPermissionPresetRegistry.viewerPermissions)
                        .not()
                        .or(
                            r.PROPOSED_POSITION_TYPE
                                .eq(
                                    "REPRESENTATIVE",
                                ).and(snapshotContains("PROPOSED", CompanyPermissionPresetRegistry.adminPermissions).not()),
                        ),
                ),
                "PROPOSED_PERMISSIONS_INVALID",
            ).otherwise(DSL.inline(null, String::class.java))
    private val effectiveStatus = DSL.`when`(r.STATUS.eq("PENDING").and(invalidation.isNotNull), "INVALIDATED").otherwise(r.STATUS)

    override fun findVisible(
        requestId: Long,
        viewer: CompanyMembershipChangeViewer,
    ): CompanyMembershipChangeRequestView? {
        val manager = managerScope(viewer)
        return selectView(manager)
            .where(r.ID.eq(requestId))
            .and(activeViewer(viewer.accountId))
            .and(r.TARGET_ACCOUNT_ID.eq(viewer.accountId).or(manager))
            .fetchOne()
            ?.let { toView(it, manager) }
    }

    override fun findCurrent(requestId: Long): CompanyMembershipChangeRequestView? {
        val manager = DSL.falseCondition()
        return selectView(manager).where(r.ID.eq(requestId)).fetchOne()?.let { toView(it, manager) }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun findPage(query: CompanyMembershipChangeRequestPageReadQuery): CompanyMembershipChangeRequestPageReadModel {
        // 현재 담당자 범위와 요청 필터를 하나의 조건으로 만들어 페이지와 전체 건수에 공통 적용한다.
        val manager = managerScope(query.viewer)
        var condition =
            activeViewer(
                query.viewer.accountId,
            ).and(if (query.mine) r.TARGET_ACCOUNT_ID.eq(query.viewer.accountId) else manager)
        query.companyId?.let { condition = condition.and(r.COMPANY_ID.eq(it)) }
        query.targetMembershipId?.let { condition = condition.and(r.TARGET_MEMBERSHIP_ID.eq(it)) }
        query.status?.let { condition = condition.and(effectiveStatus.eq(it.name)) }
        // repeatable-read 안에서 같은 DB snapshot의 건수와 정렬된 행을 읽는다.
        val total = dsl.fetchCount(selectView(manager).where(condition)).toLong()
        val content =
            selectView(manager)
                .where(condition)
                .orderBy(r.CREATED_AT.desc(), r.ID.desc())
                .limit(query.size)
                .offset(query.page.toLong() * query.size)
                .fetch()
                .map { toView(it, manager) }
        return CompanyMembershipChangeRequestPageReadModel(content, total)
    }

    /** 동일 SELECT의 join은 현재 전제를 읽기 위한 것이며 고정 snapshot을 현재 이름으로 덮어쓰지 않는다. */
    private fun selectView(manager: Condition) =
        reader
            .selectRequest(listOf(issuer.NAME, invalidation, manager))
            .leftJoin(target)
            .on(target.ID.eq(r.TARGET_MEMBERSHIP_ID))
            .leftJoin(company)
            .on(company.ID.eq(r.COMPANY_ID))
            .leftJoin(beforePosition)
            .on(beforePosition.ID.eq(r.BEFORE_POSITION_ID).and(beforePosition.COMPANY_ID.eq(r.COMPANY_ID)))
            .leftJoin(proposedPosition)
            .on(proposedPosition.ID.eq(r.PROPOSED_POSITION_ID).and(proposedPosition.COMPANY_ID.eq(r.COMPANY_ID)))
            .leftJoin(issuer)
            .on(issuer.ID.eq(r.ISSUER_ACCOUNT_ID))
            .leftJoin(targetAccount)
            .on(targetAccount.ID.eq(r.TARGET_ACCOUNT_ID))

    private fun toView(
        record: Record,
        manager: Condition,
    ) = CompanyMembershipChangeRequestView(
        reader.toRecord(record),
        record[issuer.NAME],
        record[invalidation]?.let(CompanyMembershipChangeInvalidationReason::valueOf),
        record[manager] == true,
    )

    /** 현재 활성 계정만 본인 이력이나 회사 담당자 범위를 사용할 수 있다. */
    private fun activeViewer(accountId: Long): Condition =
        DSL.exists(
            DSL
                .selectOne()
                .from(
                    ACCOUNTS,
                ).where(ACCOUNTS.ID.eq(accountId))
                .and(ACCOUNTS.STATUS.eq("ACTIVE"))
                .and(ACCOUNTS.DELETED_AT.isNull),
        )

    /** 각 필수 leaf의 존재를 비교하며 비어 있는 집합을 ADMIN이나 AGENT로 추정하지 않는다. */
    private fun snapshotContains(
        kind: String,
        required: Set<CompanyPermission>,
    ): Condition =
        required.fold<CompanyPermission, Condition>(DSL.trueCondition()) { condition, permission ->
            condition.and(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(
                            p,
                        ).where(p.REQUEST_ID.eq(r.ID))
                        .and(p.SNAPSHOT_KIND.eq(kind))
                        .and(p.PERMISSION_CODE.eq(permission.name)),
                ),
            )
        }

    /** 현재 원 소속의 실제 leaf가 필요한 등급 집합을 모두 포함하는지 검사한다. */
    private fun currentContains(required: Set<CompanyPermission>): Condition =
        required.fold<CompanyPermission, Condition>(DSL.trueCondition()) { condition, permission ->
            condition.and(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(
                            currentPermission,
                        ).where(currentPermission.MEMBERSHIP_ID.eq(target.ID))
                        .and(currentPermission.PERMISSION_CODE.eq(permission.name)),
                ),
            )
        }

    /**
     * 담당자 snapshot version을 DB에서 재확인한 후 행동 leaf·전후 대상 등급·대표자·부여 범위를 제한한다.
     * 알 수 없는 BEFORE/PROPOSED 코드를 버려 등급을 낮추지 않고 현재 ADMIN에게만 이력을 공개한다.
     */
    private fun managerScope(viewer: CompanyMembershipChangeViewer): Condition {
        val permissions = viewer.permissions ?: return DSL.falseCondition()
        val actorRole = CompanyRoleResolver().resolve(permissions)
        val actor = COMPANY_MEMBERSHIPS.`as`("change_viewer_membership")
        val currentActor =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(actor)
                    .where(actor.ID.eq(viewer.membershipId))
                    .and(actor.ACCOUNT_ID.eq(viewer.accountId))
                    .and(actor.COMPANY_ID.eq(r.COMPANY_ID))
                    .and(actor.VERSION.eq(viewer.membershipVersion))
                    .and(actor.STATUS.eq("ACTIVE")),
            )
        val allowedKinds =
            CompanyMembershipChangeKind.entries
                .filter {
                    permissions.containsAll(
                        policy.requiredPermissions(it),
                    )
                }.map { it.name }
        val base =
            currentActor
                .and(r.COMPANY_ID.eq(viewer.companyId))
                .and(r.TARGET_ACCOUNT_ID.ne(viewer.accountId))
                .and(r.KIND.`in`(allowedKinds))
        if (CompanyPermission.COMPANY_MEMBER_LIST_VIEW !in permissions) return DSL.falseCondition()
        if (actorRole == CompanyRole.ADMIN) return base
        val noRepresentative =
            r.BEFORE_POSITION_TYPE
                .ne("REPRESENTATIVE")
                .and(r.PROPOSED_POSITION_TYPE.isNull.or(r.PROPOSED_POSITION_TYPE.ne("REPRESENTATIVE")))
                .and(beforePosition.TYPE.isNull.or(beforePosition.TYPE.ne("REPRESENTATIVE")))
        val currentRepresentative =
            DSL.exists(
                DSL
                    .selectOne()
                    .from(COMPANY_POSITIONS)
                    .where(COMPANY_POSITIONS.ID.eq(target.POSITION_ID))
                    .and(COMPANY_POSITIONS.TYPE.eq("REPRESENTATIVE")),
            )
        var ranks =
            snapshotContains("BEFORE", CompanyPermissionPresetRegistry.adminPermissions)
                .not()
                .and(currentContains(CompanyPermissionPresetRegistry.adminPermissions).not())
        if (actorRole ==
            CompanyRole.VIEWER
        ) {
            ranks =
                ranks
                    .and(snapshotContains("BEFORE", CompanyPermissionPresetRegistry.agentPermissions).not())
                    .and(currentContains(CompanyPermissionPresetRegistry.agentPermissions).not())
        }
        val grantWithinScope =
            DSL.notExists(
                DSL
                    .selectOne()
                    .from(p)
                    .where(p.REQUEST_ID.eq(r.ID))
                    .and(p.SNAPSHOT_KIND.eq("PROPOSED"))
                    .and(p.PERMISSION_CODE.notIn(permissions.toSet().map { it.name })),
            )
        val permissionChange = r.KIND.`in`("PERMISSIONS", "POSITION_AND_PERMISSIONS")
        return base
            .and(unknownSnapshot.not())
            .and(noRepresentative)
            .and(currentRepresentative.not())
            .and(ranks)
            .and(permissionChange.not().or(grantWithinScope))
    }
}
