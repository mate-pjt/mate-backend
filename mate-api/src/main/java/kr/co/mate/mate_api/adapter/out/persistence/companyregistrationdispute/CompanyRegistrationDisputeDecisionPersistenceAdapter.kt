package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.adapter.out.persistence.companymerge.mergeOwnedWriteTime
import kr.co.mate.mate_api.adapter.out.persistence.companymerge.reviewOpening
import kr.co.mate.mate_api.adapter.out.persistence.companymerge.writeTime
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCleanupStartPort
import kr.co.mate.mate_api.application.port.out.companymerge.StartCompanyMergeCleanupCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDecisionPersistencePort
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecisionPolicy
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewPolicy
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyRegistrationDisputeDecisionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_REGISTRATION_DISPUTE_DECISIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 중복 판정을 확인하고 회사와 사건을 잠근 뒤 선택한 판정에 맞는 저장 작업을 호출한다. */
@Repository
internal class CompanyRegistrationDisputeDecisionPersistenceAdapter(
    private val dsl: DSLContext,
    private val cleanupStarter: CompanyMergeCleanupStartPort,
    private val cancellationWriter: CompanyRegistrationDisputeCancellationWriter,
    private val reviewerNotificationWriter: CompanyRegistrationDisputeReviewerNotificationWriter,
) : CompanyRegistrationDisputeDecisionPersistencePort {
    private val reviewPolicy = CompanyRegistrationDisputeReviewPolicy()
    private val decisionPolicy = CompanyRegistrationDisputeDecisionPolicy()

    @Transactional
    override fun decide(
        command: CompanyRegistrationDisputeDecisionPersistenceCommand,
    ): CompanyRegistrationDisputeDecisionPersistenceOutcome {
        findRequest(command)?.let { return it.toReplay(command) }
        val snapshot =
            dsl
                .select(
                    COMPANY_MERGE_CASES.ID,
                    COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID,
                    COMPANY_MERGE_CASES.SOURCE_COMPANY_ID,
                ).from(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .fetchOne() ?: return CompanyRegistrationDisputeDecisionPersistenceOutcome.NotFound
        val companyIds =
            listOfNotNull(
                snapshot[COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID],
                snapshot[COMPANY_MERGE_CASES.SOURCE_COMPANY_ID],
            ).distinct().sorted()
        val lockedCompanyIds =
            dsl
                .select(COMPANIES.ID)
                .from(COMPANIES)
                .where(COMPANIES.ID.`in`(companyIds))
                .orderBy(COMPANIES.ID)
                .forUpdate()
                .fetch(COMPANIES.ID)
        if (lockedCompanyIds.filterNotNull() != companyIds) return CompanyRegistrationDisputeDecisionPersistenceOutcome.StateConflict
        val case = lockCase(command.caseId) ?: return CompanyRegistrationDisputeDecisionPersistenceOutcome.NotFound
        findRequest(command)?.let { return it.toReplay(command) }
        if (case.verifiedCompanyId != snapshot[COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID] ||
            case.sourceCompanyId != snapshot[COMPANY_MERGE_CASES.SOURCE_COMPANY_ID]
        ) {
            return CompanyRegistrationDisputeDecisionPersistenceOutcome.StateConflict
        }
        if (case.revision != command.expectedRevision) return CompanyRegistrationDisputeDecisionPersistenceOutcome.RevisionConflict
        // 재검토는 사건만, 종료·복구 판정은 실제 회사 기록도 반영하여 이력과 최초 응답 시각을 일치시킨다.
        val caseTime = case.writeTime(command.decidedAt)
        val decidedAt =
            when (command.decision) {
                CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW -> caseTime
                CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY ->
                    dsl.mergeOwnedWriteTime(listOf(requireNotNull(case.sourceCompanyId)), caseTime)
                CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE ->
                    dsl.mergeOwnedWriteTime(listOf(requireNotNull(case.verifiedCompanyId)), caseTime)
            }
        val timedCommand = command.copy(decidedAt = decidedAt)
        val reviewReason = actionReason(case, timedCommand) ?: return CompanyRegistrationDisputeDecisionPersistenceOutcome.StateConflict
        if (!decisionPolicy.allows(reviewReason, timedCommand.decision)) {
            return CompanyRegistrationDisputeDecisionPersistenceOutcome.StateConflict
        }
        val resultRevision = timedCommand.expectedRevision + 1L
        val inserted =
            dsl
                .insertInto(COMPANY_REGISTRATION_DISPUTE_DECISIONS)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.CASE_ID, timedCommand.caseId)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.REVIEW_REASON, reviewReason.name)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECISION, timedCommand.decision.name)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.EXPECTED_REVISION, timedCommand.expectedRevision)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.RESULT_REVISION, resultRevision)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.IDEMPOTENCY_KEY, timedCommand.idempotencyKey)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.REQUEST_DIGEST, timedCommand.requestDigest)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.ACTOR_PRINCIPAL, timedCommand.actorPrincipal)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.ACTOR_OPERATOR_ID, timedCommand.actorOperatorId)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECISION_REASON, timedCommand.decisionReason)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.USER_RESPONSE, timedCommand.userResponse)
                .set(COMPANY_REGISTRATION_DISPUTE_DECISIONS.DECIDED_AT, timedCommand.decidedAt)
                .onConflictDoNothing()
                .returning(COMPANY_REGISTRATION_DISPUTE_DECISIONS.ID)
                .fetchOne()
        if (inserted == null) {
            return findRequest(timedCommand)?.toReplay(timedCommand)
                ?: CompanyRegistrationDisputeDecisionPersistenceOutcome.StateConflict
        }
        val status =
            when (timedCommand.decision) {
                CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY -> {
                    check(
                        cleanupStarter.start(
                            StartCompanyMergeCleanupCommand(
                                timedCommand.caseId,
                                requireNotNull(case.sourceCompanyId),
                                timedCommand.expectedRevision,
                                requireNotNull(case.initiatedByAccountId),
                                timedCommand.decidedAt,
                            ),
                        ),
                    ) { "운영 판정 cleanup을 시작할 수 없습니다." }
                    CompanyMergeCaseStatus.CLEANUP_PENDING
                }
                CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW -> {
                    requireReview(case, timedCommand)
                    reviewerNotificationWriter.refresh(timedCommand.caseId, requireNotNull(case.verifiedCompanyId), timedCommand.decidedAt)
                    CompanyMergeCaseStatus.REVIEW_PENDING
                }
                CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE -> {
                    cancellationWriter.cancel(case, timedCommand.expectedRevision, timedCommand.decidedAt)
                    CompanyMergeCaseStatus.VERIFICATION_CANCELLED
                }
            }
        return success(timedCommand, reviewReason, resultRevision, status, replayed = false)
    }

    /** 같은 transaction에 저장한 운영 판정 이력을 근거로 재검토를 열며 과거 source 응답·이의제기는 보존한다. */
    private fun requireReview(
        case: CompanyMergeCasesRecord,
        command: CompanyRegistrationDisputeDecisionPersistenceCommand,
    ) {
        val updated =
            dsl
                .update(COMPANY_MERGE_CASES)
                .set(COMPANY_MERGE_CASES.STATUS, CompanyMergeCaseStatus.REVIEW_PENDING.name)
                .set(COMPANY_MERGE_CASES.DECISION_DUE_AT, decisionPolicy.nextDecisionDueAt(command.decidedAt))
                .set(COMPANY_MERGE_CASES.REVIEW_OPENED_AT, command.decidedAt)
                .set(COMPANY_MERGE_CASES.REVIEW_OPEN_ORIGIN, CompanyMergeReviewOpenOrigin.ADMIN_REVIEW_REQUIRED.name)
                .set(COMPANY_MERGE_CASES.REVISION, command.expectedRevision + 1L)
                .set(COMPANY_MERGE_CASES.UPDATED_AT, command.decidedAt)
                .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .execute()
        check(updated == 1) { "회사 재검토 기한을 저장할 수 없습니다." }
    }

    /** 회사·사건 잠금 이후 실제 개시와 현재 기한을 재평가해 stale 운영 판정의 저장을 막는다. */
    private fun actionReason(
        case: CompanyMergeCasesRecord,
        command: CompanyRegistrationDisputeDecisionPersistenceCommand,
    ): CompanyRegistrationDisputeReviewReason? =
        reviewPolicy
            .actionRequired(
                CompanyMergeCaseType.valueOf(requireNotNull(case.type)),
                CompanyMergeCaseStatus.valueOf(requireNotNull(case.status)),
                case.reviewOpening()?.openedAt,
                case.decisionDueAt,
                case.appealSubmittedAt,
                command.decidedAt,
            )?.reason

    private fun lockCase(caseId: Long): CompanyMergeCasesRecord? =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .forUpdate()
            .fetchOne()

    private fun findRequest(command: CompanyRegistrationDisputeDecisionPersistenceCommand) =
        dsl
            .selectFrom(COMPANY_REGISTRATION_DISPUTE_DECISIONS)
            .where(COMPANY_REGISTRATION_DISPUTE_DECISIONS.ACTOR_PRINCIPAL.eq(command.actorPrincipal))
            .and(COMPANY_REGISTRATION_DISPUTE_DECISIONS.IDEMPOTENCY_KEY.eq(command.idempotencyKey))
            .fetchOne()

    private fun CompanyRegistrationDisputeDecisionsRecord.toReplay(
        command: CompanyRegistrationDisputeDecisionPersistenceCommand,
    ): CompanyRegistrationDisputeDecisionPersistenceOutcome =
        if (requestDigest != command.requestDigest) {
            CompanyRegistrationDisputeDecisionPersistenceOutcome.IdempotencyConflict
        } else {
            val decision = CompanyRegistrationDisputeDecision.valueOf(requireNotNull(decision))
            success(
                command.copy(caseId = requireNotNull(caseId), decision = decision),
                CompanyRegistrationDisputeReviewReason.valueOf(requireNotNull(reviewReason)),
                requireNotNull(resultRevision),
                resultStatus(decision),
                replayed = true,
                decidedAt = requireNotNull(decidedAt),
            )
        }

    private fun success(
        command: CompanyRegistrationDisputeDecisionPersistenceCommand,
        reviewReason: CompanyRegistrationDisputeReviewReason,
        revision: Long,
        status: CompanyMergeCaseStatus,
        replayed: Boolean,
        decidedAt: OffsetDateTime = command.decidedAt,
    ) = CompanyRegistrationDisputeDecisionPersistenceOutcome.Success(
        command.caseId,
        reviewReason,
        command.decision,
        revision,
        status,
        decidedAt,
        replayed,
    )

    private fun resultStatus(decision: CompanyRegistrationDisputeDecision) =
        when (decision) {
            CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY -> CompanyMergeCaseStatus.CLEANUP_PENDING
            CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW -> CompanyMergeCaseStatus.REVIEW_PENDING
            CompanyRegistrationDisputeDecision.CANCEL_VERIFICATION_AND_RESTORE_SOURCE -> CompanyMergeCaseStatus.VERIFICATION_CANCELLED
        }
}
