package kr.co.mate.mate_api.adapter.out.persistence.companymerge
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeSendPersistencePort
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendState
import kr.co.mate.mate_api.domain.notification.AccountNotificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_SEND_ROUNDS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

/** 기존 회사→사건 잠금 순서로 철회·응답·만료를 직렬화하고 회차 이력을 보존한다. */
@Repository
class CompanyMergeSendPersistenceAdapter(
    private val dsl: DSLContext,
    private val requests: CompanyMergeNotificationWriter,
    private val proposals: CompanyMergeProposalNotificationWriter,
) : CompanyMergeSendPersistencePort {
    private val policy = CompanyMergeSendPolicy()

    @Transactional
    override fun change(
        command: CompanyMergeSendCommand,
        resend: Boolean,
        now: OffsetDateTime,
    ): CompanyMergePersistenceOutcome {
        val request = command.kind == CompanyMergeSendKind.REQUEST
        val case =
            lockCrossCompanyRoundCase(dsl, command.caseId, command.companyId, sourceSide = request)
                ?: return CompanyMergePersistenceOutcome.NotFound
        // 개인 발송자 식별 대신 현재 활성 소속과 leaf를 매 요청 검증한다.
        val permission = if (request) "COMPANY_MERGE_REQUEST" else "COMPANY_MERGE_REVIEW"
        val membership =
            dsl
                .select(
                    COMPANY_MEMBERSHIPS.ID,
                ).from(
                    COMPANY_MEMBERSHIPS,
                ).join(COMPANY_MEMBERSHIP_PERMISSIONS)
                .on(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                .where(
                    COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(command.actorAccountId),
                ).and(
                    COMPANY_MEMBERSHIPS.COMPANY_ID.eq(command.companyId),
                ).and(
                    COMPANY_MEMBERSHIPS.STATUS.eq("ACTIVE"),
                ).and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(permission))
                .fetchOne(COMPANY_MEMBERSHIPS.ID)
                ?: return CompanyMergePersistenceOutcome.Forbidden
        val records = CompanyMergeRoundRecords(dsl)
        if (resend) {
            val replay =
                dsl
                    .selectFrom(
                        COMPANY_MERGE_SEND_ROUNDS,
                    ).where(
                        COMPANY_MERGE_SEND_ROUNDS.CASE_ID.eq(command.caseId),
                    ).and(COMPANY_MERGE_SEND_ROUNDS.COMMAND_ID.eq(command.commandId))
                    .fetchOne()
            if (replay !=
                null
            ) {
                return if (replay.kind == command.kind.name &&
                    replay.previousRoundId == command.roundId &&
                    replay.commandRevision == command.expectedRevision &&
                    replay.sentByAccountId == command.actorAccountId &&
                    replay.message == command.message
                ) {
                    CompanyMergePersistenceOutcome.Success(command.caseId, case.revision!!)
                } else {
                    CompanyMergePersistenceOutcome.StateConflict
                }
            }
        }
        if (case.revision != command.expectedRevision) return CompanyMergePersistenceOutcome.RevisionConflict
        val id = if (request) case.requestRoundId else case.proposalRoundId
        if (id != command.roundId) return CompanyMergePersistenceOutcome.StateConflict
        val round =
            records.find(command.caseId, command.kind, id)
                ?: return CompanyMergePersistenceOutcome.StateConflict
        val state = CompanyMergeSendState.valueOf(round.state!!)
        val at = case.writeTime(now, round.sentAt, round.closedAt)
        val due = case.proposalResponseDueAt ?: case.decisionDueAt
        val pending = case.status == "REVIEW_PENDING"
        if (resend) {
            if (!policy.canResend(
                    state,
                    pending,
                    case.reviewOpening() != null,
                    due,
                    at,
                )
            ) {
                return CompanyMergePersistenceOutcome.StateConflict
            }
            val newId =
                records.insert(
                    command.caseId,
                    command.kind,
                    command.actorAccountId,
                    membership,
                    command.message,
                    at,
                    command.roundId,
                    command.commandId,
                    command.expectedRevision,
                )
            if (request) {
                records.close(case, CompanyMergeSendKind.PROPOSAL, CompanyMergeSendState.SUPERSEDED, at)
                dsl
                    .update(
                        COMPANY_MERGE_CASES,
                    ).set(
                        COMPANY_MERGE_CASES.REVIEW_OPENED_AT,
                        at,
                    ).set(COMPANY_MERGE_CASES.REVIEW_OPEN_ORIGIN, "SOURCE_REQUEST")
                    .where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                    .execute()
                requests.notifyReviewers(
                    command.caseId,
                    case.verifiedCompanyId!!,
                    AccountNotificationType.COMPANY_MERGE_REQUEST_RECEIVED,
                    at,
                    eventRevision =
                        command.expectedRevision + 1,
                )
            } else {
                proposals.notifySource(dsl, command.caseId, case.sourceCompanyId!!, case.proposalResponseDueAt!!, at, newId)
            }
        } else {
            val progressed =
                if (request) {
                    records.progressed(case) || case.reviewOpening()?.origin != CompanyMergeReviewOpenOrigin.SOURCE_REQUEST
                } else {
                    case.reviewOpening() !=
                        null ||
                        case.proposalResponseDecision != null
                }
            if (!policy.canWithdraw(command.kind, state, pending, progressed, due, at)) return CompanyMergePersistenceOutcome.StateConflict
            records.close(case, command.kind, CompanyMergeSendState.WITHDRAWN, at, command.actorAccountId, membership)
        }
        val updated =
            dsl
                .update(
                    COMPANY_MERGE_CASES,
                ).set(
                    COMPANY_MERGE_CASES.REVISION,
                    command.expectedRevision + 1,
                ).set(
                    COMPANY_MERGE_CASES.UPDATED_AT,
                    at,
                ).where(COMPANY_MERGE_CASES.ID.eq(command.caseId))
                .and(COMPANY_MERGE_CASES.REVISION.eq(command.expectedRevision))
                .execute()
        check(updated == 1) { "회사 통합 회차 revision을 저장할 수 없습니다." }
        return CompanyMergePersistenceOutcome.Success(command.caseId, command.expectedRevision + 1)
    }
}
