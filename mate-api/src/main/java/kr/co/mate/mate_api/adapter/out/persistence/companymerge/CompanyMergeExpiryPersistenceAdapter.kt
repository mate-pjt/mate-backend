package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupStartPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.StartCompanyMergeCleanupCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCleanupEligibilityPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 원본 회사와 사건을 잠근 뒤 제안 무응답 검토 개시 또는 보호 만료 정리를 원자적으로 저장한다. */
@Repository
class CompanyMergeExpiryPersistenceAdapter(
    private val dsl: DSLContext,
    private val cleanupStarter: CompanyMergeCleanupStartPort,
    private val notifications: CompanyMergeProposalNotificationWriter,
) : CompanyMergeExpiryPersistencePort {
    private val policy = CompanyMergeCleanupEligibilityPolicy()
    private val proposalPolicy = CompanyMergeProposalPolicy()

    @Transactional
    override fun expireNext(now: OffsetDateTime): Boolean {
        // 기존 mutation 경로와 같은 company -> case 순서로 잠근 뒤 공용 cleanup-start 경계에 전이를 위임한다.
        val candidate = findCandidate(CompanyMergeWriteTime.resolve(now)) ?: return false
        val sourceCompanyId = requireNotNull(candidate.sourceCompanyId)
        if (!lockActiveSourceCompany(sourceCompanyId)) return false
        val case = lockCase(requireNotNull(candidate.id)) ?: return false
        if (case.sourceCompanyId != sourceCompanyId) return false
        val effectiveAt = case.writeTime(now)
        // 응답과 같은 행 잠금 아래 무응답을 재확인한다. 이 분기는 검토 개시와 알림만 저장한다.
        if (proposalPolicy.canOpenAfterTimeout(
                enumValueOf(requireNotNull(case.type)),
                enumValueOf(requireNotNull(case.status)),
                case.reviewOpening() != null,
                case.proposedAt,
                case.proposalResponseDueAt,
                case.proposalResponseDecision?.let { CompanyMergeProposalResponseDecision.valueOf(it) },
                effectiveAt,
            )
        ) {
            openReview(case, effectiveAt)
            return true
        }
        if (!isDue(case, effectiveAt)) return false
        return cleanupStarter.start(
            StartCompanyMergeCleanupCommand(
                requireNotNull(case.id),
                sourceCompanyId,
                requireNotNull(case.revision),
                requireNotNull(case.initiatedByAccountId),
                effectiveAt,
            ),
        )
    }

    /** 현재 기한이 도달한 미응답 제안, 제안 없는 미신청 사건, 미이의 거절 사건만 후보로 읽는다. */
    private fun findCandidate(now: OffsetDateTime): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.TYPE.eq(CompanyMergeCaseType.CROSS_COMPANY.name))
            .and(
                COMPANY_MERGE_CASES.STATUS
                    .eq(CompanyMergeCaseStatus.REVIEW_PENDING.name)
                    .and(COMPANY_MERGE_CASES.REVIEW_REQUESTED_AT.isNull)
                    .and(COMPANY_MERGE_CASES.REVIEW_OPENED_AT.isNull)
                    .and(
                        COMPANY_MERGE_CASES.PROPOSED_AT.isNull
                            .and(COMPANY_MERGE_CASES.DECISION_DUE_AT.le(now))
                            .or(
                                COMPANY_MERGE_CASES.PROPOSED_AT.isNotNull
                                    .and(COMPANY_MERGE_CASES.PROPOSAL_RESPONSE_DECISION.isNull)
                                    .and(COMPANY_MERGE_CASES.PROPOSAL_RESPONSE_DUE_AT.le(now)),
                            ),
                    ).or(
                        COMPANY_MERGE_CASES.STATUS
                            .eq(CompanyMergeCaseStatus.REJECTED.name)
                            .and(COMPANY_MERGE_CASES.APPEAL_DUE_AT.le(now)),
                    ),
            ).andExists(
                dsl
                    .selectOne()
                    .from(COMPANIES)
                    .where(COMPANIES.ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID))
                    .and(COMPANIES.DELETED_AT.isNull),
            ).orderBy(
                org.jooq.impl.DSL
                    .coalesce(
                        COMPANY_MERGE_CASES.APPEAL_DUE_AT,
                        COMPANY_MERGE_CASES.PROPOSAL_RESPONSE_DUE_AT,
                        COMPANY_MERGE_CASES.DECISION_DUE_AT,
                    ),
                COMPANY_MERGE_CASES.ID,
            ).limit(1)
            .fetchOne()

    /** 사건 잠금을 유지한 transaction에 실제 사람의 신청을 만들지 않고 자동 개시와 알림을 함께 기록한다. */
    private fun openReview(
        case: CompanyMergeCasesRecord,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.REVIEW_OPENED_AT, now)
                .set(COMPANY_MERGE_CASES.REVIEW_OPEN_ORIGIN, CompanyMergeReviewOpenOrigin.TARGET_PROPOSAL_TIMEOUT.name)
                .set(COMPANY_MERGE_CASES.REVISION, requireNotNull(case.revision) + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, now)
                .where(COMPANY_MERGE_CASES.ID.eq(case.id))
                .and(COMPANY_MERGE_CASES.REVISION.eq(case.revision))
                .execute()
        check(updated == 1) { "무응답 합치기 검토 개시를 저장할 수 없습니다." }
        notifications.notifyTarget(
            dsl,
            requireNotNull(case.id),
            requireNotNull(case.verifiedCompanyId),
            AccountNotificationType.COMPANY_MERGE_REVIEW_OPENED,
            now,
        )
    }

    /** 회사 다음에 사건을 잠가 응답·신청·worker의 동시 전이를 직렬화한다. 없는 사건은 null이다. */
    private fun lockCase(caseId: Long): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .forUpdate()
            .fetchOne()

    /** 삭제되지 않은 원본 회사를 잠근 경우만 true를 반환해 정리와 가입 변경을 직렬화한다. */
    private fun lockActiveSourceCompany(sourceCompanyId: Long): Boolean =
        dsl
            .select(COMPANIES.ID)
            .from(COMPANIES)
            .where(COMPANIES.ID.eq(sourceCompanyId))
            .and(COMPANIES.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne() != null

    /** 잠금 이후의 현재 개시·제안 사실로 실제 삭제 보호 만료를 다시 판정한다. */
    private fun isDue(
        case: CompanyMergeCasesRecord,
        now: OffsetDateTime,
    ): Boolean =
        policy.isDue(
            enumValueOf(requireNotNull(case.type)),
            enumValueOf(requireNotNull(case.status)),
            case.reviewOpening() != null,
            case.decisionDueAt,
            case.appealDueAt,
            now,
            hasProposal = case.proposedAt != null,
        )
}
