package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ApproveCompanyMergeRepresentativesCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeActionAvailabilityResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeManualSettingsResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDecisionResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDraftCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberSelector
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeRepresentativeApprovalState
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeManualSettingsCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMembersCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FinalizeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FindCurrentCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.FindCurrentCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.RejectCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RequestCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RequestCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.ApproveCompanyMergeRepresentativesPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseView
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDecisionAction
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDecisionReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberSelection
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeManualSettingsPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeMembersPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RejectCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RequestCompanyMergePersistenceCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeAppealDeadlinePolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeFinalizePolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDraft
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewAvailabilityPolicy
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendState
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 합치기 case 상세을 actor가 접근할 수 있는 회사 범위로만 조회한다. */
@Service
class CompanyMergeQueryService(
    private val queryPort: CompanyMergeQueryPort,
    private val clock: Clock,
) : GetCompanyMergeCaseUseCase,
    FindCurrentCompanyMergeCaseUseCase {
    override fun get(query: GetCompanyMergeCaseQuery): CompanyMergeCaseResult {
        requirePositive(query.actorAccountId, query.companyId, query.caseId)
        return queryPort.findCase(query.actorAccountId, query.companyId, query.caseId)?.toResult(now()) ?: notFound()
    }

    override fun find(query: FindCurrentCompanyMergeCaseQuery): CompanyMergeCaseResult? {
        requirePositive(query.actorAccountId, query.companyId)
        return queryPort.findCurrentCase(query.actorAccountId, query.companyId)?.toResult(now())
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)
}

/** source 구성원의 자유 메시지를 정규화해 최초 합치기 요청을 저장한다. */
@Service
class CompanyMergeRequestService(
    private val commands: CompanyMergeCommandPersistencePort,
    private val queryPort: CompanyMergeQueryPort,
    private val clock: Clock,
) : RequestCompanyMergeUseCase {
    override fun request(command: RequestCompanyMergeCommand): CompanyMergeCaseResult {
        requirePositive(command.actorAccountId, command.sourceCompanyId, command.caseId, command.expectedRevision)
        val message = normalizedOptional(command.message, 1000)
        requireSuccess(
            commands.request(
                RequestCompanyMergePersistenceCommand(
                    command.actorAccountId,
                    command.sourceCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    message,
                    OffsetDateTime.now(clock),
                ),
            ),
        )
        return queryPort.findCase(command.actorAccountId, command.sourceCompanyId, command.caseId)?.toResult(OffsetDateTime.now(clock))
            ?: notFound()
    }
}

/** reviewer 입력을 검증해 구성원 초안·설정·대표자 승인과 case 종료 transaction으로 전달한다. */
@Service
class CompanyMergeReviewService(
    private val commands: CompanyMergeCommandPersistencePort,
    private val queryPort: CompanyMergeQueryPort,
    private val clock: Clock,
) : ReviewCompanyMergeUseCase {
    private val appealDeadlinePolicy = CompanyMergeAppealDeadlinePolicy()

    override fun decideMember(command: DecideCompanyMergeMemberCommand): CompanyMergeCaseResult =
        decide(
            command.actorAccountId,
            command.verifiedCompanyId,
            command.caseId,
            command.expectedRevision,
            CompanyMergeMemberSelector.Memberships(setOf(command.sourceMembershipId)),
            command.decision,
            command.draft,
        )

    override fun decideMembers(command: DecideCompanyMergeMembersCommand): CompanyMergeCaseResult {
        when (val selector = command.selector) {
            is CompanyMergeMemberSelector.SourcePosition -> requirePositive(selector.sourcePositionId)
            is CompanyMergeMemberSelector.Memberships -> {
                if (selector.sourceMembershipIds.isEmpty() || selector.sourceMembershipIds.size > 200) invalidInput()
                requirePositive(*selector.sourceMembershipIds.toLongArray())
            }
        }
        return decide(
            command.actorAccountId,
            command.verifiedCompanyId,
            command.caseId,
            command.expectedRevision,
            command.selector,
            command.decision,
            command.draft,
        )
    }

    override fun decideManualSettings(command: DecideCompanyMergeManualSettingsCommand): CompanyMergeCaseResult {
        requirePositive(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        if (command.decision !in setOf(CompanyMergeManualSettingsDecision.TRANSFER, CompanyMergeManualSettingsDecision.SKIP)) {
            invalidInput()
        }
        return mutate(
            command.actorAccountId,
            command.verifiedCompanyId,
            command.caseId,
            commands.decideManualSettings(
                DecideCompanyMergeManualSettingsPersistenceCommand(
                    command.actorAccountId,
                    command.verifiedCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    command.decision,
                    now(),
                ),
            ),
        )
    }

    override fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesCommand): CompanyMergeCaseResult {
        requireReviewIdentity(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        return mutate(
            command.actorAccountId,
            command.verifiedCompanyId,
            command.caseId,
            commands.approveRepresentatives(
                ApproveCompanyMergeRepresentativesPersistenceCommand(
                    command.actorAccountId,
                    command.verifiedCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    now(),
                ),
            ),
        )
    }

    override fun reject(command: RejectCompanyMergeCommand): CompanyMergeCaseResult {
        requireReviewIdentity(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        val rejectedAt = now()
        return mutate(
            command.actorAccountId,
            command.verifiedCompanyId,
            command.caseId,
            commands.reject(
                RejectCompanyMergePersistenceCommand(
                    command.actorAccountId,
                    command.verifiedCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    normalizedRequired(command.reason, 500),
                    rejectedAt,
                    appealDeadlinePolicy.calculate(rejectedAt),
                ),
            ),
        )
    }

    override fun finalize(command: FinalizeCompanyMergeCommand): CompanyMergeCaseResult {
        requireReviewIdentity(command.actorAccountId, command.verifiedCompanyId, command.caseId, command.expectedRevision)
        return mutate(
            command.actorAccountId,
            command.verifiedCompanyId,
            command.caseId,
            commands.finalize(
                FinalizeCompanyMergePersistenceCommand(
                    command.actorAccountId,
                    command.verifiedCompanyId,
                    command.caseId,
                    command.expectedRevision,
                    now(),
                ),
            ),
        )
    }

    private fun decide(
        actorAccountId: Long,
        verifiedCompanyId: Long,
        caseId: Long,
        expectedRevision: Long,
        selector: CompanyMergeMemberSelector,
        decision: CompanyMergeMemberReviewDecision,
        input: CompanyMergeMemberDraftCommand?,
    ): CompanyMergeCaseResult {
        requirePositive(actorAccountId, verifiedCompanyId, caseId, expectedRevision)
        if (decision == CompanyMergeMemberReviewDecision.REJECT && input != null) invalidInput()
        // HTTP 입력의 권한 코드를 도메인 값으로 검증·변환한 뒤 선택 범위와 함께 persistence에 전달한다.
        val draft = input?.toDomain()
        return mutate(
            actorAccountId,
            verifiedCompanyId,
            caseId,
            commands.decideMembers(
                DecideCompanyMergeMembersPersistenceCommand(
                    actorAccountId,
                    verifiedCompanyId,
                    caseId,
                    expectedRevision,
                    selector.toPersistence(),
                    decision.toPersistence(),
                    draft,
                    now(),
                ),
            ),
        )
    }

    private fun CompanyMergeMemberDraftCommand.toDomain(): CompanyMergeMemberDraft {
        if (extraPermissionCodes.size != extraPermissionCodes.distinct().size) invalidInput()
        val extras =
            extraPermissionCodes
                .map { code ->
                    CompanyPermission.entries.firstOrNull { it.name == code } ?: invalidInput()
                }.toSet()
        return CompanyMergeMemberDraft(
            representative,
            targetPositionId,
            targetPositionName?.let { normalizedRequired(it, 30) },
            permissionPreset,
            extras,
        )
    }

    private fun mutate(
        actorAccountId: Long,
        companyId: Long,
        caseId: Long,
        outcome: CompanyMergePersistenceOutcome,
    ): CompanyMergeCaseResult {
        requirePositive(actorAccountId, companyId, caseId)
        // persistence의 세부 실패 결과를 API 오류로 바꾼 뒤 변경된 case를 다시 읽어 최신 revision과 버튼 상태를 반환한다.
        requireSuccess(outcome)
        return queryPort.findCase(actorAccountId, companyId, caseId)?.toResult(now()) ?: notFound()
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private fun requireReviewIdentity(
        actorAccountId: Long,
        companyId: Long,
        caseId: Long,
        revision: Long,
    ) = requirePositive(actorAccountId, companyId, caseId, revision)
}

private fun requireSuccess(outcome: CompanyMergePersistenceOutcome) {
    when (outcome) {
        is CompanyMergePersistenceOutcome.Success -> Unit
        CompanyMergePersistenceOutcome.NotFound -> notFound()
        CompanyMergePersistenceOutcome.Forbidden -> fail(CompanyMergeErrorCode.REVIEW_FORBIDDEN)
        CompanyMergePersistenceOutcome.RevisionConflict -> fail(CompanyMergeErrorCode.REVISION_CONFLICT)
        CompanyMergePersistenceOutcome.StateConflict -> fail(CompanyMergeErrorCode.STATE_CONFLICT)
        CompanyMergePersistenceOutcome.InvalidDecision -> fail(CompanyMergeErrorCode.INVALID_REVIEW_DECISION)
        CompanyMergePersistenceOutcome.RepresentativeApprovalRequired ->
            fail(CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED)
    }
}

private fun requirePositive(vararg values: Long) {
    if (values.any { it <= 0L }) invalidInput()
}

private fun normalizedOptional(
    value: String?,
    maxLength: Int,
): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > maxLength || it.any(Char::isISOControl)) invalidInput() }

private fun normalizedRequired(
    value: String,
    maxLength: Int,
): String = normalizedOptional(value, maxLength) ?: invalidInput()

private fun invalidInput(): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)

private fun notFound(): Nothing = fail(CompanyMergeErrorCode.CASE_NOT_FOUND)

private fun fail(errorCode: CompanyMergeErrorCode): Nothing = throw MateException(errorCode)

private fun CompanyMergeMemberSelector.toPersistence(): CompanyMergeMemberSelection =
    when (this) {
        is CompanyMergeMemberSelector.SourcePosition -> CompanyMergeMemberSelection.SourcePosition(sourcePositionId)
        is CompanyMergeMemberSelector.Memberships -> CompanyMergeMemberSelection.Memberships(sourceMembershipIds)
    }

private fun CompanyMergeMemberReviewDecision.toPersistence(): CompanyMergeMemberDecisionAction =
    when (this) {
        CompanyMergeMemberReviewDecision.APPROVE -> CompanyMergeMemberDecisionAction.APPROVE
        CompanyMergeMemberReviewDecision.REJECT -> CompanyMergeMemberDecisionAction.REJECT
    }

/** persistence가 구분한 actor view를 그대로 지켜 source에게 다른 구성원 상세를 섞지 않는다. */
internal fun CompanyMergeCaseView.toResult(now: OffsetDateTime): CompanyMergeCaseResult {
    val visibleMembers =
        when (this) {
            is CompanyMergeCaseView.Source -> listOfNotNull(ownMember)
            is CompanyMergeCaseView.Reviewer -> members
        }
    val visibleManualSettings =
        (this as? CompanyMergeCaseView.Reviewer)?.manualSettings?.let {
            CompanyMergeManualSettingsResult(
                it.userConfirmedIndustryCount,
                it.manualCapabilityCount,
                it.manualCertificationCount,
                it.hasBidNoticePreference,
            )
        }
    val actions = actionAvailability(now)
    return CompanyMergeCaseResult(
        caseId = case.caseId,
        type = case.type,
        status = case.status,
        verifiedCompanyId = case.verifiedCompanyId,
        verifiedCompanyName = case.verifiedCompanyName,
        sourceCompanyId = case.sourceCompanyId,
        sourceCompanyName = case.sourceCompanyName,
        revision = case.revision,
        reviewRequested = case.reviewRequested,
        requestMessage = case.requestMessage,
        manualSettingsDecision = case.manualSettingsDecision,
        decisionDueAt = case.decisionDueAt,
        rejectedAt = case.rejectedAt,
        appealDueAt = case.appealDueAt,
        appealSubmittedAt = case.appealSubmittedAt,
        finalizedAt = case.finalizedAt,
        finalizedMemberCount = case.finalizedMemberCount,
        cleanupStartedAt = case.cleanupStartedAt,
        cleanupCompletedAt = case.cleanupCompletedAt,
        actions = actions,
        members = visibleMembers.map { it.toResult(includeEmails = actions.canReview == true) },
        manualSettings = visibleManualSettings,
        proposal = case.proposal,
        proposalResponse = case.proposalResponse,
        reviewOpening = case.reviewOpening,
        rejectionOrigin = case.rejectionOrigin,
        requestRound = case.requestRound,
        proposalRound = case.proposalRound,
        rejectionReason = sourceVisibleRejectionReason(),
    )
}

/** 원본 회사 조회 응답에 담을 검토자 거절 사유다. 노출 조건은 CompanyMergeCaseResult.rejectionReason을 따르고, 해당하지 않으면 null이다. */
private fun CompanyMergeCaseView.sourceVisibleRejectionReason(): String? =
    case.rejectionReason.takeIf {
        this is CompanyMergeCaseView.Source && case.rejectionOrigin == CompanyMergeRejectionOrigin.TARGET_REVIEW_REJECTED
    }

/** 현재 검토 상태·actor 권한·반영 예정 구성원을 조합해 화면 행동을 계산한다. 저장 시점의 동시 변경까지 보장하지 않는다. */
private fun CompanyMergeCaseView.actionAvailability(now: OffsetDateTime): CompanyMergeActionAvailabilityResult {
    val contactPolicy = CompanyMergeContactPolicy()
    val reviewPolicy = CompanyMergeReviewAvailabilityPolicy()
    val proposalPolicy = CompanyMergeProposalPolicy()
    val reviewOpened = case.reviewOpening != null || case.reviewRequested
    val sendPolicy =
        kr.co.mate.mate_api.domain.companymerge
            .CompanyMergeSendPolicy()
    val pendingRound = case.type == CompanyMergeCaseType.CROSS_COMPANY && case.status == CompanyMergeCaseStatus.REVIEW_PENDING
    val due = case.proposal?.responseDueAt ?: case.decisionDueAt
    if (this is CompanyMergeCaseView.Source) {
        return CompanyMergeActionAvailabilityResult(
            canRequest =
                case.requestRound == null &&
                    reviewPolicy.canRequest(
                        case.type,
                        case.status,
                        reviewOpened,
                        case.proposal?.responseDueAt ?: case.decisionDueAt,
                        now,
                    ) &&
                    CompanyPermission.COMPANY_MERGE_REQUEST in actorPermissions,
            canReview = null,
            canEditPosition = null,
            canManagePermissions = null,
            canAssignRepresentative = null,
            canDecideManualSettings = null,
            canApproveRepresentatives = null,
            canReject = null,
            canFinalize = null,
            canAppeal =
                CompanyPermission.COMPANY_APPEAL_SUBMIT in actorPermissions &&
                    contactPolicy.canSubmitAppeal(case.type, case.status, case.appealDueAt, now),
            canSubmitInquiry =
                contactPolicy.canSubmitInquiry(
                    case.type,
                    case.status,
                    reviewOpened,
                    case.proposal?.responseDueAt ?: case.decisionDueAt,
                    case.appealDueAt,
                    now,
                ),
            representativeApprovalState = null,
            canWithdrawRequest =
                CompanyPermission.COMPANY_MERGE_REQUEST in actorPermissions &&
                    sendPolicy.canWithdraw(
                        CompanyMergeSendKind.REQUEST,
                        case.requestRound?.status,
                        pendingRound,
                        case.reviewProgress ||
                            case.reviewOpening?.origin !=
                            CompanyMergeReviewOpenOrigin.SOURCE_REQUEST,
                        due,
                        now,
                    ),
            canResendRequest =
                CompanyPermission.COMPANY_MERGE_REQUEST in actorPermissions &&
                    sendPolicy.canResend(case.requestRound?.status, pendingRound, reviewOpened, due, now),
            canRespondToProposal =
                CompanyPermission.COMPANY_MERGE_REQUEST in actorPermissions &&
                    (
                        case.proposalRound == null ||
                            case.proposalRound.status == CompanyMergeSendState.ACTIVE
                    ) &&
                    proposalPolicy.canRespond(
                        case.type,
                        case.status,
                        reviewOpened,
                        case.proposal?.proposedAt,
                        case.proposal?.responseDueAt,
                        case.proposalResponse?.decision,
                        now,
                    ),
        )
    }
    this as CompanyMergeCaseView.Reviewer
    val pending = case.status == CompanyMergeCaseStatus.REVIEW_PENDING
    val reviewStateOpen = pending && reviewPolicy.canReview(case.type, reviewOpened)
    val reviewable = reviewStateOpen && facts.actorCaseReviewer
    val approvalState =
        when {
            facts.existingRepresentativeCount == 0 || facts.selectedRepresentativeMembershipIds.isEmpty() ->
                CompanyMergeRepresentativeApprovalState.NOT_REQUIRED
            facts.representativeApprovalValid -> CompanyMergeRepresentativeApprovalState.APPROVED
            else -> CompanyMergeRepresentativeApprovalState.REQUIRED
        }
    // 기존 검토 조건에 더해 확정 관리자 또는 승인 시 전체 leaf를 받을 구성원이 남는지 확인한다.
    val canFinalize =
        reviewable &&
            (facts.confirmedActiveAdminCount > 0 || members.any { it.appliesAdminPermissions() }) &&
            runCatching {
                CompanyMergeFinalizePolicy().requireFinalizable(
                    reviewOpened,
                    members.map { it.decision },
                    case.manualSettingsDecision,
                    facts.existingRepresentativeCount,
                    facts.selectedRepresentativeMembershipIds,
                    facts.representativeApprovalValid,
                )
            }.isSuccess
    val effectiveAdmin =
        CompanyRoleResolver().resolve(CompanyPermissionSet.of(facts.actorPermissions)) == CompanyRole.ADMIN
    return CompanyMergeActionAvailabilityResult(
        canRequest = null,
        canReview = reviewable,
        canEditPosition = reviewable && CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT in facts.actorPermissions,
        canManagePermissions = reviewable && CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE in facts.actorPermissions,
        canAssignRepresentative = reviewable && effectiveAdmin,
        canDecideManualSettings =
            reviewable &&
                case.type == CompanyMergeCaseType.CROSS_COMPANY &&
                CompanyPermission.COMPANY_INFORMATION_EDIT in facts.actorPermissions,
        canApproveRepresentatives =
            reviewStateOpen && facts.actorRepresentative && approvalState == CompanyMergeRepresentativeApprovalState.REQUIRED,
        canReject = reviewable && case.type == CompanyMergeCaseType.CROSS_COMPANY,
        canFinalize = canFinalize,
        canAppeal = null,
        canSubmitInquiry = null,
        representativeApprovalState = approvalState,
        canWithdrawProposal =
            CompanyPermission.COMPANY_MERGE_REVIEW in facts.actorPermissions &&
                sendPolicy.canWithdraw(
                    CompanyMergeSendKind.PROPOSAL,
                    case.proposalRound?.status,
                    pendingRound,
                    reviewOpened || case.proposalResponse != null,
                    due,
                    now,
                ),
        canResendProposal =
            CompanyPermission.COMPANY_MERGE_REVIEW in facts.actorPermissions &&
                sendPolicy.canResend(case.proposalRound?.status, pendingRound, reviewOpened, due, now),
        canPropose =
            facts.actorCaseReviewer &&
                proposalPolicy.canPropose(
                    case.type,
                    case.status,
                    reviewOpened,
                    case.proposal?.proposedAt,
                    case.decisionDueAt,
                    now,
                ),
    )
}

/** 승인 결정의 preset과 추가 leaf를 합친 적용 예정 집합만 판정한다. 미결정·거절·초안 누락은 관리자를 만들지 않는다. */
private fun CompanyMergeMemberDecisionReadModel.appliesAdminPermissions(): Boolean {
    if (decision != CompanyMergeMemberDecisionStatus.APPROVED) return false
    val preset = permissionPreset ?: return false
    val appliedPermissions = CompanyPermissionSet.of(CompanyPermissionPresetRegistry.permissionsFor(preset).toSet() + extraPermissions)
    return CompanyRoleResolver().resolve(appliedPermissions) == CompanyRole.ADMIN
}

/** 본인 상태 조회나 대표자 승인만 가능한 조회에서는 구성원이 보여도 두 이메일은 공개하지 않는다. */
private fun CompanyMergeMemberDecisionReadModel.toResult(includeEmails: Boolean): CompanyMergeMemberDecisionResult =
    CompanyMergeMemberDecisionResult(
        sourceMembershipId,
        sourceAccountId,
        displayName,
        sourcePositionId,
        sourcePositionType,
        sourcePositionName,
        sourcePermissions,
        decision,
        targetRepresentative,
        targetPositionId,
        targetPositionName,
        permissionPreset,
        extraPermissions,
        email.takeIf { includeEmails },
        googleVerifiedEmail.takeIf { includeEmails },
    )
