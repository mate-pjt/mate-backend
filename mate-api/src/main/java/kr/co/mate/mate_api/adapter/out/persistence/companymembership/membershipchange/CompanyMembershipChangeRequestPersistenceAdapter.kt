package kr.co.mate.mate_api.adapter.out.persistence.companymembership.membershipchange

import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestCompleteCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestPort
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.CompanyMembershipChangeRequestRecord
import kr.co.mate.mate_api.application.port.out.companymembership.membershipchange.PendingCompanyMembershipChangeRequestConflictException
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeProposal
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeSnapshotKind
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUEST_PERMISSIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/** 요청 row와 불변 권한 snapshot을 저장하고 PENDING/version 조건으로 한 번만 종료한다. */
@Repository
class CompanyMembershipChangeRequestPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyMembershipChangeRequestPort {
    private val requests = COMPANY_MEMBERSHIP_CHANGE_REQUESTS
    private val permissions = COMPANY_MEMBERSHIP_CHANGE_REQUEST_PERMISSIONS

    private val reader = CompanyMembershipChangeRequestRowReader(dsl)

    override fun findById(requestId: Long): CompanyMembershipChangeRequestRecord? =
        reader
            .selectRequest()
            .where(requests.ID.eq(requestId))
            .fetchOne()
            ?.let(reader::toRecord)

    override fun findPendingByTarget(targetMembershipId: Long): CompanyMembershipChangeRequestRecord? =
        reader
            .selectRequest()
            .where(
                requests.TARGET_MEMBERSHIP_ID
                    .eq(
                        targetMembershipId,
                    ).and(requests.STATUS.eq(CompanyMembershipChangeRequestStatus.PENDING.name)),
            ).fetchOne()
            ?.let(reader::toRecord)

    override fun findByIdForUpdate(requestId: Long): CompanyMembershipChangeRequestRecord? =
        reader
            .selectRequest()
            .where(requests.ID.eq(requestId))
            .forUpdate()
            .fetchOne()
            ?.let(reader::toRecord)

    @Transactional
    override fun insert(command: CompanyMembershipChangeRequestInsertCommand): CompanyMembershipChangeRequestRecord =
        membershipChangeWrite("uq_cmcr_pending_target", { PendingCompanyMembershipChangeRequestConflictException() }) {
            val proposal = command.proposal
            proposal.validateForCreation()
            // 제안 row를 먼저 저장한 뒤 세 시점의 전체 권한을 같은 transaction에서 묶는다.
            val row =
                dsl
                    .insertInto(requests)
                    .set(requests.COMPANY_ID, command.companyId)
                    .set(requests.TARGET_MEMBERSHIP_ID, command.targetMembershipId)
                    .set(requests.TARGET_ACCOUNT_ID, command.targetAccountId)
                    .set(requests.ISSUER_MEMBERSHIP_ID, command.issuerMembershipId)
                    .set(requests.ISSUER_ACCOUNT_ID, command.issuerAccountId)
                    .set(requests.KIND, proposal.kind.name)
                    .set(requests.EXPECTED_MEMBERSHIP_VERSION, command.expectedMembershipVersion)
                    .set(requests.BEFORE_POSITION_ID, proposal.beforePosition.id)
                    .set(requests.BEFORE_POSITION_VERSION, proposal.beforePosition.version)
                    .set(requests.BEFORE_POSITION_TYPE, proposal.beforePosition.type.name)
                    .set(requests.BEFORE_POSITION_NAME, proposal.beforePosition.name)
                    .set(requests.PROPOSED_POSITION_ID, proposal.proposedPosition?.id)
                    .set(requests.PROPOSED_POSITION_VERSION, proposal.proposedPosition?.version)
                    .set(requests.PROPOSED_POSITION_TYPE, proposal.proposedPosition?.type?.name)
                    .set(requests.PROPOSED_POSITION_NAME, proposal.proposedPosition?.name)
                    .set(
                        requests.PROPOSED_MEMBERSHIP_STATUS,
                        if (proposal.kind ==
                            CompanyMembershipChangeKind.REMOVE
                        ) {
                            "REMOVED"
                        } else {
                            "ACTIVE"
                        },
                    ).set(requests.STATUS, CompanyMembershipChangeRequestStatus.PENDING.name)
                    .set(requests.VERSION, 1L)
                    .set(requests.CREATED_AT, command.createdAt)
                    .returning()
                    .fetchSingle()
            insertPermissions(requireNotNull(row.id), proposal)
            requireNotNull(findById(requireNotNull(row.id)))
        }

    override fun complete(command: CompanyMembershipChangeRequestCompleteCommand): Boolean =
        membershipChangeWrite {
            dsl
                .update(requests)
                .set(requests.STATUS, command.status.name)
                .set(requests.VERSION, requests.VERSION.plus(1L))
                .set(requests.PROCESSED_AT, command.processedAt)
                .set(requests.PROCESSED_BY_ACCOUNT_ID, command.processedByAccountId)
                .set(requests.APPLIED_MEMBERSHIP_VERSION, command.appliedMembershipVersion)
                .set(requests.INVALIDATION_REASON, command.invalidationReason?.name)
                .where(
                    requests.ID
                        .eq(command.requestId)
                        .and(requests.VERSION.eq(command.expectedVersion))
                        .and(requests.STATUS.eq(CompanyMembershipChangeRequestStatus.PENDING.name)),
                ).execute() == 1
        }

    /** REMOVE는 PROPOSED 집합 자체를 저장하지 않는다. 도메인이 검증한 불변 집합만 한 batch로 기록한다. */
    private fun insertPermissions(
        requestId: Long,
        proposal: CompanyMembershipChangeProposal,
    ) {
        val snapshots =
            listOfNotNull(
                CompanyMembershipChangeSnapshotKind.BEFORE to proposal.beforePermissions,
                proposal.proposedPermissions?.let { CompanyMembershipChangeSnapshotKind.PROPOSED to it },
                CompanyMembershipChangeSnapshotKind.ISSUER to proposal.issuerPermissions,
            )
        val inserts =
            snapshots.flatMap { (snapshot, values) ->
                values.toCodes().map { permission ->
                    dsl
                        .insertInto(permissions)
                        .set(permissions.REQUEST_ID, requestId)
                        .set(permissions.REQUEST_KIND, proposal.kind.name)
                        .set(permissions.SNAPSHOT_KIND, snapshot.name)
                        .set(permissions.PERMISSION_CODE, permission)
                }
            }
        dsl.batch(inserts).execute()
    }
}
