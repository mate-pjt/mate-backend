package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeInvalidationReason
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePermissionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangePositionSnapshot
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeProposal
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeSnapshotKind
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUEST_PERMISSIONS
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.SelectFieldOrAsterisk
import org.jooq.impl.DSL

/** 요청 row와 전체 권한을 하나의 SELECT로 복원하는 내부 SQL 구성 요소다. */
internal class CompanyMembershipChangeRequestRowReader(
    private val dsl: DSLContext,
) {
    private val requests = COMPANY_MEMBERSHIP_CHANGE_REQUESTS
    private val permissions = COMPANY_MEMBERSHIP_CHANGE_REQUEST_PERMISSIONS
    private val permissionSnapshots =
        DSL
            .multiset(
                DSL
                    .select(permissions.SNAPSHOT_KIND, permissions.PERMISSION_CODE)
                    .from(permissions)
                    .where(permissions.REQUEST_ID.eq(requests.ID)),
            ).convertFrom { rows -> rows.groupBy({ requireNotNull(it.value1()) }, { requireNotNull(it.value2()) }) }

    /**
     * 요청과 권한을 같은 DB snapshot에서 읽어 source 정리와 조회가 겹쳐도 부분 이력이 노출되지 않게 한다.
     * @param extra 현재 전제·권한 판정을 함께 읽을 추가 SQL projection
     * @return 아직 권한·ID·페이지 조건을 적용하지 않은 요청 SELECT
     */
    fun selectRequest(extra: List<SelectFieldOrAsterisk> = emptyList()) =
        dsl.select(requests.fields().toList() + permissionSnapshots + extra).from(requests)

    /**
     * @param record 요청 row와 전체 snapshot multiset을 함께 선택한 결과
     * @return 현재 catalog로 재승인하지 않고 복원한 고정 요청 이력
     */
    fun toRecord(record: Record): CompanyMembershipChangeRequestRecord {
        val row = record.into(requests)
        val snapshots = requireNotNull(record[permissionSnapshots])
        val kind = CompanyMembershipChangeKind.valueOf(requireNotNull(row.kind))
        val proposal =
            CompanyMembershipChangeProposal(
                kind,
                CompanyMembershipChangePositionSnapshot(
                    requireNotNull(row.beforePositionId),
                    requireNotNull(row.beforePositionVersion),
                    CompanyPositionType.valueOf(requireNotNull(row.beforePositionType)),
                    requireNotNull(row.beforePositionName),
                ),
                CompanyMembershipChangePermissionSnapshot.restore(snapshots[CompanyMembershipChangeSnapshotKind.BEFORE.name].orEmpty()),
                row.proposedPositionId?.let { positionId ->
                    CompanyMembershipChangePositionSnapshot(
                        positionId,
                        requireNotNull(row.proposedPositionVersion),
                        CompanyPositionType.valueOf(requireNotNull(row.proposedPositionType)),
                        requireNotNull(row.proposedPositionName),
                    )
                },
                if (kind == CompanyMembershipChangeKind.REMOVE) {
                    null
                } else {
                    CompanyMembershipChangePermissionSnapshot.restore(
                        snapshots[CompanyMembershipChangeSnapshotKind.PROPOSED.name].orEmpty(),
                    )
                },
                CompanyMembershipChangePermissionSnapshot.restore(snapshots[CompanyMembershipChangeSnapshotKind.ISSUER.name].orEmpty()),
            )
        return CompanyMembershipChangeRequestRecord(
            requireNotNull(row.id),
            requireNotNull(row.companyId),
            requireNotNull(row.targetMembershipId),
            requireNotNull(row.targetAccountId),
            requireNotNull(row.issuerMembershipId),
            requireNotNull(row.issuerAccountId),
            requireNotNull(row.expectedMembershipVersion),
            proposal,
            CompanyMembershipChangeRequestStatus.valueOf(requireNotNull(row.status)),
            requireNotNull(row.version),
            requireNotNull(row.createdAt),
            row.processedAt,
            row.processedByAccountId,
            row.appliedMembershipVersion,
            row.invalidationReason?.let(CompanyMembershipChangeInvalidationReason::valueOf),
        )
    }
}
