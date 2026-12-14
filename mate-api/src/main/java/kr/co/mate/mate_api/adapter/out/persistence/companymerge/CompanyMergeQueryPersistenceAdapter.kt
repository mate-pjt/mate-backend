package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCaseView
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeManualSettingsReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeMemberDecisionReadModel
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeQueryPort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeReviewerFactsReadModel
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposal
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponse
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRepresentativeDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRepresentativeSelection
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendRound
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_SOCIAL_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_REPRESENTATIVE_APPROVALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.SelectFieldOrAsterisk
import org.jooq.SelectJoinStep
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** source 본인 상태와 verified 회사의 검토 상세를 서로 다른 조회 경로로 만든다. */
@Repository
class CompanyMergeQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val memberships: CompanyMembershipTransactionPort,
) : CompanyMergeQueryPort {
    private val memberContacts = ACCOUNTS.`as`("member_contacts")

    override fun findCurrentCase(
        actorAccountId: Long,
        companyId: Long,
    ): CompanyMergeCaseView? {
        val caseId =
            dsl
                .select(COMPANY_MERGE_CASES.ID)
                .from(COMPANY_MERGE_CASES)
                .where(
                    COMPANY_MERGE_CASES.STATUS.`in`(
                        CompanyMergeCaseStatus.REVIEW_PENDING.name,
                        CompanyMergeCaseStatus.REJECTED.name,
                        CompanyMergeCaseStatus.APPEAL_SUBMITTED.name,
                    ),
                ).and(
                    COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID
                        .eq(companyId)
                        .or(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(companyId)),
                ).fetchOne(COMPANY_MERGE_CASES.ID) ?: return null
        return findCase(actorAccountId, companyId, caseId)
    }

    override fun findCase(
        actorAccountId: Long,
        companyId: Long,
        caseId: Long,
    ): CompanyMergeCaseView? {
        val case =
            dsl
                .selectFrom(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(caseId))
                .and(
                    COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID
                        .eq(companyId)
                        .or(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.eq(companyId)),
                ).fetchOne() ?: return null
        val companyNames =
            dsl
                .select(COMPANIES.ID, COMPANIES.COMPANY_NAME)
                .from(COMPANIES)
                .where(COMPANIES.ID.`in`(requireNotNull(case.verifiedCompanyId), requireNotNull(case.sourceCompanyId)))
                .fetchMap(COMPANIES.ID, COMPANIES.COMPANY_NAME)
        val rounds = CompanyMergeRoundRecords(dsl)
        val requestRound = case.requestRoundId?.let { rounds.find(caseId, CompanyMergeSendKind.REQUEST, it) ?: return null }
        val proposalRound = case.proposalRoundId?.let { rounds.find(caseId, CompanyMergeSendKind.PROPOSAL, it) ?: return null }
        val common =
            CompanyMergeCaseReadModel(
                caseId = requireNotNull(case.id),
                type = enumValueOf(requireNotNull(case.type)),
                status = enumValueOf(requireNotNull(case.status)),
                verifiedCompanyId = requireNotNull(case.verifiedCompanyId),
                verifiedCompanyName = requireNotNull(companyNames[case.verifiedCompanyId]),
                sourceCompanyId = requireNotNull(case.sourceCompanyId),
                sourceCompanyName = requireNotNull(companyNames[case.sourceCompanyId]),
                revision = requireNotNull(case.revision),
                reviewRequested = case.hasActiveRequest(),
                requestMessage = if (requestRound == null) case.reviewRequestMessage else requestRound.message,
                manualSettingsDecision = enumValueOf(requireNotNull(case.manualSettingsDecision)),
                decisionDueAt = case.decisionDueAt,
                rejectedAt = case.rejectedAt,
                appealDueAt = case.appealDueAt,
                appealSubmittedAt = case.appealSubmittedAt,
                finalizedAt = case.finalizedAt,
                finalizedMemberCount = case.finalizedMemberCount,
                cleanupStartedAt = case.cleanupStartedAt,
                cleanupCompletedAt = case.cleanupCompletedAt,
                proposal =
                    case.proposedAt?.let {
                        CompanyMergeProposal(
                            if (proposalRound == null) case.proposalMessage else proposalRound.message,
                            it,
                            requireNotNull(case.proposalResponseDueAt),
                        )
                    },
                proposalResponse =
                    case.proposalRespondedAt?.let {
                        CompanyMergeProposalResponse(
                            enumValueOf(requireNotNull(case.proposalResponseDecision)),
                            it,
                            case.proposalDeclineReason,
                        )
                    },
                reviewOpening = case.reviewOpening(),
                requestRound = requestRound?.let { CompanyMergeSendRound(it.id!!, enumValueOf(it.state!!), it.sentAt!!, it.message) },
                proposalRound = proposalRound?.let { CompanyMergeSendRound(it.id!!, enumValueOf(it.state!!), it.sentAt!!, it.message) },
                reviewProgress = rounds.progressed(case),
                rejectionOrigin =
                    case.rejectedAt?.let {
                        case.rejectionOrigin?.let { value -> enumValueOf<CompanyMergeRejectionOrigin>(value) }
                            ?: CompanyMergeRejectionOrigin.TARGET_REVIEW_REJECTED
                    },
                rejectionReason = case.rejectionReason,
            )
        val reviewerActor = reviewerActor(case, actorAccountId, companyId)
        if (reviewerActor != null) {
            // 검토 개시 전에는 상세 SQL 자체를 실행하지 않아 비활성 버튼 뒤로 source 정보가 노출되지 않게 한다.
            val opened = common.reviewOpening != null
            val emailAccess =
                if (opened && reviewerActor.caseReviewer && common.status == CompanyMergeCaseStatus.REVIEW_PENDING) {
                    currentReviewerAccess(case, actorAccountId)
                } else {
                    null
                }
            val members = if (opened) readMembers(caseId, emailAccess) else emptyList()
            return CompanyMergeCaseView.Reviewer(
                case = common,
                members = members,
                manualSettings = if (opened) readManualSettings(requireNotNull(case.sourceCompanyId)) else null,
                facts =
                    readReviewerFacts(
                        caseId,
                        requireNotNull(case.verifiedCompanyId),
                        enumValueOf(requireNotNull(case.type)),
                        reviewerActor,
                        members,
                        requireNotNull(case.revision),
                    ),
            )
        }
        if (companyId != case.sourceCompanyId) return null
        val ownMember = readOwnMember(caseId, actorAccountId)
        val activeMembershipId =
            dsl
                .select(COMPANY_MEMBERSHIPS.ID)
                .from(COMPANY_MEMBERSHIPS)
                .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(actorAccountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .fetchOne(COMPANY_MEMBERSHIPS.ID)
        if (ownMember == null && activeMembershipId == null) return null
        // snapshot에 없던 적격 source 응답자도 자신의 절차는 읽고, 과거 snapshot의 권한으로 새 행동을 열지 않는다.
        val actorPermissions =
            if (activeMembershipId == null) {
                emptySet()
            } else {
                dsl
                    .select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                    .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(activeMembershipId))
                    .fetchSet(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                    .filterNotNull()
                    .mapTo(linkedSetOf()) { CompanyPermission.valueOf(it) }
            }
        val requestSender = requestRound?.sentByAccountId ?: case.reviewRequestedByAccountId
        val sourceCase =
            common.copy(
                requestMessage = common.requestMessage.takeIf { requestSender == actorAccountId },
                requestRound = common.requestRound?.let { it.copy(message = it.message.takeIf { requestSender == actorAccountId }) },
            )
        return CompanyMergeCaseView.Source(sourceCase, ownMember, actorPermissions)
    }

    /** 같은 회사의 일반 검토는 최초 인증자만 하고, 기존 대표자는 필요한 대표자 승인 정보만 읽는다. */
    private fun reviewerActor(
        case: CompanyMergeCasesRecord,
        actorAccountId: Long,
        companyId: Long,
    ): ReviewerActor? {
        if (companyId != case.verifiedCompanyId) return null
        val actor =
            dsl
                .select(COMPANY_MEMBERSHIPS.ID, COMPANY_POSITIONS.TYPE)
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(actorAccountId))
                .and(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(companyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .fetchOne() ?: return null
        val permissions =
            dsl
                .select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(actor[COMPANY_MEMBERSHIPS.ID]))
                .fetch(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                .filterNotNull()
                .mapTo(linkedSetOf()) { CompanyPermission.valueOf(it) }
        if (CompanyPermission.COMPANY_MERGE_REVIEW !in permissions) return null
        val positionType = enumValueOf<CompanyPositionType>(requireNotNull(actor[COMPANY_POSITIONS.TYPE]))
        val actorCaseReviewer =
            case.type != CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name || actorAccountId == case.initiatedByAccountId
        if (!actorCaseReviewer && positionType != CompanyPositionType.REPRESENTATIVE) return null
        return ReviewerActor(positionType, actorCaseReviewer, permissions)
    }

    /** 대표자 승인 기록과 확정 관리자 수를 읽어 화면 판단에 전달한다. 회사 잠금 없는 조회이므로 저장 시 재검증이 필요하다. */
    private fun readReviewerFacts(
        caseId: Long,
        verifiedCompanyId: Long,
        caseType: CompanyMergeCaseType,
        actor: ReviewerActor,
        members: List<CompanyMergeMemberDecisionReadModel>,
        caseRevision: Long,
    ): CompanyMergeReviewerFactsReadModel {
        // 구성원 승인안에서 현재 대표자의 동의가 필요한 후보를 계산한다.
        val selection =
            CompanyMergeRepresentativeSelection.requiringApproval(
                caseType,
                members.map {
                    CompanyMergeRepresentativeDecision(
                        it.sourceMembershipId,
                        it.sourcePositionType,
                        it.decision == CompanyMergeMemberDecisionStatus.APPROVED,
                        it.targetRepresentative == true,
                    )
                },
            )
        val selectedRepresentativeIds = selection.membershipIds
        val existingRepresentativeCount =
            dsl
                .selectCount()
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .where(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(verifiedCompanyId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANY_POSITIONS.TYPE.eq(CompanyPositionType.REPRESENTATIVE.name))
                .fetchOne(0, Int::class.java) ?: 0
        // 같은 후보와 revision에 대한 승인 기록인지 확인할 값과 현재 확정 관리자 수를 함께 전달한다.
        val approval =
            dsl
                .select(
                    COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVED_CASE_REVISION,
                    COMPANY_MERGE_REPRESENTATIVE_APPROVALS.SELECTION_FINGERPRINT,
                ).from(COMPANY_MERGE_REPRESENTATIVE_APPROVALS)
                .where(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID.eq(caseId))
                .fetchOne()
        return CompanyMergeReviewerFactsReadModel(
            actorRepresentative = actor.positionType == CompanyPositionType.REPRESENTATIVE,
            actorCaseReviewer = actor.caseReviewer,
            actorPermissions = actor.permissions,
            existingRepresentativeCount = existingRepresentativeCount,
            confirmedActiveAdminCount = memberships.countActiveAdmins(verifiedCompanyId),
            selectedRepresentativeMembershipIds = selectedRepresentativeIds,
            representativeApprovalValid =
                selection.approvalMatches(
                    caseRevision,
                    approval?.get(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.APPROVED_CASE_REVISION),
                    approval?.get(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.SELECTION_FINGERPRINT),
                ),
        )
    }

    private data class ReviewerActor(
        val positionType: CompanyPositionType,
        val caseReviewer: Boolean,
        val permissions: Set<CompanyPermission>,
    )

    private fun readOwnMember(
        caseId: Long,
        actorAccountId: Long,
    ): CompanyMergeMemberDecisionReadModel? {
        val rows =
            memberSelect(emailAccess = null)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(caseId))
                .and(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID.eq(actorAccountId))
                .fetch()
        return mapMembers(caseId, rows).singleOrNull()
    }

    /** 검토자에게 필요한 구성원 정보를 사건 단위로 묶어 읽는다. 이메일 공개 범위는 구성원별 결정과 무관하다. */
    private fun readMembers(
        caseId: Long,
        emailAccess: Condition?,
    ): List<CompanyMergeMemberDecisionReadModel> {
        val rows =
            memberSelect(emailAccess)
                .where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(caseId))
                .orderBy(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID)
                .fetch()
        return mapMembers(caseId, rows)
    }

    /** 사건 조회 뒤 통합이 확정되면서 얻은 권한으로 이전 팀원의 이메일을 볼 수 없도록 같은 SQL에서 재확인한다. */
    private fun currentReviewerAccess(
        case: CompanyMergeCasesRecord,
        actorAccountId: Long,
    ): Condition {
        val cases = COMPANY_MERGE_CASES
        return DSL.exists(
            dsl
                .selectOne()
                .from(cases)
                .join(COMPANY_MEMBERSHIPS)
                .on(COMPANY_MEMBERSHIPS.COMPANY_ID.eq(cases.VERIFIED_COMPANY_ID))
                .join(COMPANY_MEMBERSHIP_PERMISSIONS)
                .on(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(COMPANY_MEMBERSHIPS.ID))
                .where(cases.ID.eq(case.id))
                .and(cases.STATUS.eq(CompanyMergeCaseStatus.REVIEW_PENDING.name))
                .and(cases.VERIFIED_COMPANY_ID.eq(case.verifiedCompanyId))
                .and(cases.SOURCE_COMPANY_ID.eq(case.sourceCompanyId))
                .and(cases.REVISION.eq(case.revision))
                // 이전 버전 신청도 포함해 검토 개시를 판정한 근거가 모두 그대로여야 한다.
                .and(cases.REVIEW_OPENED_AT.isNotDistinctFrom(case.reviewOpenedAt))
                .and(cases.REVIEW_OPEN_ORIGIN.isNotDistinctFrom(case.reviewOpenOrigin))
                .and(cases.REVIEW_REQUESTED_AT.isNotDistinctFrom(case.reviewRequestedAt))
                .and(cases.REQUEST_ROUND_STATE.isNotDistinctFrom(case.requestRoundState))
                .and(cases.TYPE.ne(CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW.name).or(cases.INITIATED_BY_ACCOUNT_ID.eq(actorAccountId)))
                .and(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(actorAccountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq(CompanyMembershipStatus.ACTIVE.name))
                .and(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE.eq(CompanyPermission.COMPANY_MERGE_REVIEW.name)),
        )
    }

    /** 검토 자격이 바뀌면 팀원 목록은 유지하고 연락 이메일과 Google 확인 이메일을 함께 비운다. */
    private fun memberSelect(emailAccess: Condition?): SelectJoinStep<Record> {
        val fields = mutableListOf<SelectFieldOrAsterisk>(COMPANY_MERGE_MEMBER_DECISIONS.asterisk(), ACCOUNTS.NAME)
        if (emailAccess != null) {
            fields.add(memberContacts.EMAIL)
            fields.add(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL)
        }
        val query =
            dsl
                .select(fields)
                .from(COMPANY_MERGE_MEMBER_DECISIONS)
                .join(ACCOUNTS)
                .on(ACCOUNTS.ID.eq(COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID))
        if (emailAccess == null) return query
        return query
            .leftJoin(memberContacts)
            .on(memberContacts.ID.eq(ACCOUNTS.ID))
            .and(emailAccess)
            .leftJoin(ACCOUNT_SOCIAL_IDENTITIES)
            .on(ACCOUNT_SOCIAL_IDENTITIES.ACCOUNT_ID.eq(memberContacts.ID))
            .and(ACCOUNT_SOCIAL_IDENTITIES.PROVIDER.eq(SocialAuthProvider.GOOGLE.name))
    }

    /** 구성원 수와 무관하게 source 권한과 승인 extra 권한을 각각 한 번씩 묶어서 읽는다. */
    private fun mapMembers(
        caseId: Long,
        records: List<Record>,
    ): List<CompanyMergeMemberDecisionReadModel> {
        if (records.isEmpty()) return emptyList()
        val membershipIds = records.map { requireNotNull(it[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID]) }
        val sourcePermissions =
            dsl
                .select(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID, COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.`in`(membershipIds))
                .orderBy(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID, COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                .fetchGroups(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID, COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
        val extras =
            dsl
                .select(
                    COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID,
                    COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE,
                ).from(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS)
                .where(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.CASE_ID.eq(caseId))
                .and(COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID.`in`(membershipIds))
                .orderBy(
                    COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID,
                    COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE,
                ).fetchGroups(
                    COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.SOURCE_MEMBERSHIP_ID,
                    COMPANY_MERGE_MEMBER_DECISION_EXTRA_PERMISSIONS.PERMISSION_CODE,
                )
        return records.map { record ->
            val sourceMembershipId = requireNotNull(record[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID])
            toMember(
                record,
                sourcePermissions[sourceMembershipId].orEmpty().filterNotNull().mapTo(linkedSetOf()) { CompanyPermission.valueOf(it) },
                extras[sourceMembershipId].orEmpty().filterNotNull().mapTo(linkedSetOf()) { CompanyPermission.valueOf(it) },
            )
        }
    }

    private fun toMember(
        record: Record,
        sourcePermissions: Set<CompanyPermission>,
        extras: Set<CompanyPermission>,
    ): CompanyMergeMemberDecisionReadModel {
        val sourceMembershipId = requireNotNull(record[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_MEMBERSHIP_ID])
        return CompanyMergeMemberDecisionReadModel(
            sourceMembershipId = sourceMembershipId,
            sourceAccountId = requireNotNull(record[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_ACCOUNT_ID]),
            displayName = record[ACCOUNTS.NAME].orEmpty(),
            sourcePositionId = requireNotNull(record[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_ID]),
            sourcePositionType = enumValueOf(requireNotNull(record[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_TYPE])),
            sourcePositionName = requireNotNull(record[COMPANY_MERGE_MEMBER_DECISIONS.SOURCE_POSITION_NAME]),
            sourcePermissions = sourcePermissions,
            decision = enumValueOf(requireNotNull(record[COMPANY_MERGE_MEMBER_DECISIONS.DECISION])),
            targetRepresentative = record[COMPANY_MERGE_MEMBER_DECISIONS.TARGET_REPRESENTATIVE],
            targetPositionId = record[COMPANY_MERGE_MEMBER_DECISIONS.TARGET_POSITION_ID],
            targetPositionName = record[COMPANY_MERGE_MEMBER_DECISIONS.TARGET_POSITION_NAME],
            permissionPreset = record[COMPANY_MERGE_MEMBER_DECISIONS.PERMISSION_PRESET]?.let(CompanyPermissionPreset::valueOf),
            extraPermissions = extras,
            email = record.field(memberContacts.EMAIL)?.let { record[it] },
            googleVerifiedEmail = record.field(ACCOUNT_SOCIAL_IDENTITIES.LAST_VERIFIED_EMAIL)?.let { record[it] },
        )
    }

    private fun readManualSettings(sourceCompanyId: Long): CompanyMergeManualSettingsReadModel =
        CompanyMergeManualSettingsReadModel(
            userConfirmedIndustryCount =
                dsl.fetchCount(
                    COMPANY_INDUSTRIES,
                    COMPANY_INDUSTRIES.COMPANY_ID
                        .eq(sourceCompanyId)
                        .and(COMPANY_INDUSTRIES.VALUE_SOURCE.eq("USER_CONFIRMED"))
                        .and(COMPANY_INDUSTRIES.DELETED_AT.isNull),
                ),
            manualCapabilityCount =
                dsl.fetchCount(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES,
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID
                        .eq(sourceCompanyId)
                        .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE.eq("ADMIN_MANUAL"))
                        .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE.isTrue),
                ),
            manualCertificationCount =
                dsl.fetchCount(
                    COMPANY_PUBLIC_CERTIFICATION_VALUES,
                    COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID
                        .eq(sourceCompanyId)
                        .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE.eq("ADMIN_MANUAL"))
                        .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE.isTrue),
                ),
            hasBidNoticePreference =
                dsl.fetchExists(
                    dsl
                        .selectOne()
                        .from(COMPANIES)
                        .where(COMPANIES.ID.eq(sourceCompanyId))
                        .and(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE.isNotNull),
                ),
        )
}
