package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupClaim
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupFailure
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupPolicy
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyDocumentsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeFinalizedCleanupJobsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CLEANUP_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 회사→사건→job→소유 행→문서 순으로 잠그고 현재 정리 가능 여부와 실제 선행 시각을 읽는다. */
@Component
internal class FinalizedCompanyMergeCleanupGuard(
    private val dsl: DSLContext,
    private val references: FinalizedCompanyMergeDocumentReferenceReader,
    private val ownedTime: FinalizedCompanyMergeOwnedTimeReader,
) {
    private val policy = FinalizedCompanyMergeCleanupPolicy()

    /**
     * @param claim 성공 정리 전용 테이블에서 얻은 작업 소유권
     * @param requestedAt 이번 준비·완료의 Clock 시각
     * @return 잠근 작업·문서와 시각 및 보호 사유. 소유권 상실·만료·잘못된 대상이면 null
     * @throws RuntimeException 잠긴 문서는 기다리지 않고 transaction 전체 rollback을 호출자에게 요구한다
     */
    fun lock(
        claim: CompanyMergeCleanupClaim,
        requestedAt: OffsetDateTime,
    ): LockedFinalizedCompanyMergeCleanup? {
        val initial = dsl.selectFrom(COMPANY_MERGE_CASES).where(COMPANY_MERGE_CASES.ID.eq(claim.caseId)).fetchOne() ?: return null
        val ids = listOf(requireNotNull(initial.sourceCompanyId), requireNotNull(initial.verifiedCompanyId)).distinct().sorted()
        val companies =
            dsl
                .selectFrom(COMPANIES)
                .where(COMPANIES.ID.`in`(ids))
                .orderBy(COMPANIES.ID)
                .forUpdate()
                .fetch()
                .associateBy { it.id }
        val case =
            dsl
                .selectFrom(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(claim.caseId))
                .and(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(claim.sourceCompanyId))
                .forUpdate()
                .fetchOne() ?: return null
        val source = companies[claim.sourceCompanyId] ?: return null
        if (case.verifiedCompanyId !in companies) return null
        val table = COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
        val job =
            dsl
                .selectFrom(table)
                .where(table.ID.eq(claim.jobId))
                .and(table.CASE_ID.eq(claim.caseId))
                .and(table.SOURCE_COMPANY_ID.eq(claim.sourceCompanyId))
                .and(table.STATE.eq("PROCESSING"))
                .and(table.LEASE_OWNER.eq(claim.leaseOwner))
                .and(table.ATTEMPT_COUNT.eq(claim.attemptCount))
                .and(table.LEASE_UNTIL.eq(claim.leaseUntil))
                .and(table.LEASE_UNTIL.gt(CompanyMergeWriteTime.resolve(requestedAt)))
                .forUpdate()
                .fetchOne() ?: return null

        // 현재 회사 연결과 활성 소속이 바뀌는 경계를 확보한 뒤 현재 사용 흔적을 다시 판단한다.
        val identities =
            dsl
                .selectFrom(BUSINESS_IDENTITIES)
                .where(
                    BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID
                        .eq(claim.sourceCompanyId)
                        .or(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(claim.sourceCompanyId)),
                ).orderBy(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
                .forUpdate()
                .fetch()
        val memberships =
            dsl
                .selectFrom(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(claim.sourceCompanyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq("ACTIVE"))
                .orderBy(COMPANY_MEMBERSHIPS.ID)
                .forUpdate()
                .fetch()
        dsl
            .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
            .from(COMPANY_MEMBERSHIP_INVITATIONS)
            .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(claim.sourceCompanyId))
            .orderBy(COMPANY_MEMBERSHIP_INVITATIONS.ID)
            .forUpdate()
            .fetch()
        // 비동기 메일 완료는 회사·초대를 잠그지 않고 전송 행만 바꾸므로 별도로 잠근 뒤 실제 완료 시각을 읽는다.
        val deliveries = COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES
        dsl
            .select(deliveries.INVITATION_ID, deliveries.DELIVERY_VERSION)
            .from(deliveries)
            .where(
                deliveries.INVITATION_ID.`in`(
                    dsl
                        .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                        .from(COMPANY_MEMBERSHIP_INVITATIONS)
                        .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(claim.sourceCompanyId)),
                ),
            ).orderBy(deliveries.INVITATION_ID, deliveries.DELIVERY_VERSION)
            .forUpdate()
            .fetch()
        // 기존 문서 완료는 문서→회사 순서다. 회사 잠금을 가진 채 문서를 기다리지 않아 역순 교착을 피한다.
        val documents =
            dsl
                .selectFrom(COMPANY_DOCUMENTS)
                .where(COMPANY_DOCUMENTS.COMPANY_ID.eq(claim.sourceCompanyId))
                .orderBy(COMPANY_DOCUMENTS.ID)
                .forUpdate()
                .noWait()
                .fetch()
        val protected = if (documents.isEmpty()) emptySet() else references.protectedDocumentIds(claim.sourceCompanyId)
        val otherCleanup =
            dsl.fetchExists(
                COMPANY_MERGE_CLEANUP_JOBS,
                COMPANY_MERGE_CLEANUP_JOBS.SOURCE_COMPANY_ID
                    .eq(
                        claim.sourceCompanyId,
                    ).or(COMPANY_MERGE_CLEANUP_JOBS.CASE_ID.eq(claim.caseId)),
            ) ||
                documents.any { it.companyMergeCleanupCaseId != null && it.companyMergeCleanupCaseId != claim.caseId }
        val eligible =
            policy.canRegister(
                enumValueOf(requireNotNull(case.type)),
                enumValueOf(requireNotNull(case.status)),
                claim.sourceCompanyId,
                requireNotNull(case.verifiedCompanyId),
                source.deletedAt != null,
            ) &&
                source.verificationStatus == "UNVERIFIED"
        val failure =
            policy.blockingReason(
                eligible,
                memberships.isNotEmpty(),
                identities.isNotEmpty(),
                otherCleanup,
                protected.isNotEmpty(),
                documents.any { it.id in protected && it.purgeState == "PROCESSING" },
            )
        val effectiveAt =
            dsl.mergeOwnedWriteTime(
                listOf(claim.sourceCompanyId),
                case.writeTime(
                    requestedAt,
                    source.deletedAt,
                    ownedTime.latestOccurredAt(claim.sourceCompanyId),
                    job.createdAt,
                    job.updatedAt,
                    job.lastStartedAt,
                    job.lastFailedAt,
                    job.documentsScheduledAt,
                    *documents
                        .flatMap {
                            listOf(it.createdAt, it.updatedAt, it.deletedAt, it.purgedAt, it.purgeLastStartedAt, it.purgeLastFailedAt)
                        }.toTypedArray(),
                ),
            )
        if (!effectiveAt.isBefore(requireNotNull(job.leaseUntil))) return null
        return LockedFinalizedCompanyMergeCleanup(job, documents, effectiveAt, failure)
    }
}

/** 현재 transaction에서 잠근 원본 문서와 작업, 보정 시각, 전체 보류 사유다. */
internal data class LockedFinalizedCompanyMergeCleanup(
    val job: CompanyMergeFinalizedCleanupJobsRecord,
    val documents: List<CompanyDocumentsRecord>,
    val effectiveAt: OffsetDateTime,
    val failure: FinalizedCompanyMergeCleanupFailure?,
)
