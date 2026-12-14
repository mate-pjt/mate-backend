package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.adapter.out.persistence.companymerge.CompanyMergeProposalWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyActiveAdminRefreshCancellationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyAutomaticG2bProfileInvalidationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyAutomaticIndustryInvalidationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProcurementPerformanceDetachmentWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.CompanyProfileProposalInvalidationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyprofile.LockedSignupProfileRun
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CompanyIndustryPrimaryConfirmationWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CompanyRegistrationProfilePromotionCoordinator
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CorrectionSelectedIndustryMembershipWriter
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.CorrectionTargetProfileReconciliationCoordinator
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.LockedCompanyRegistrationProfilePromotion
import kr.co.mate.mate_api.adapter.out.persistence.companyregistration.promotion.VerifiedCorrectionTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.RegisterVerifiedCompanyPersistenceCommand
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionClearReason
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionEnrichmentStatus
import kr.co.mate.mate_api.domain.businessidentity.AccountBusinessConnectionStatus
import kr.co.mate.mate_api.domain.businessidentity.BusinessIdentityStatus
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionSelectionPolicy
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentVersionStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseSummary
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationEdit
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConfirmedProfile
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictResolution
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictResolutionFailure
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictResolutionPolicy
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationMode
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPosition
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPositionSelection
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustryRequirement
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationPrimaryIndustrySource
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationRequestDigestPolicy
import kr.co.mate.mate_api.generated.jooq.tables.records.AccountBusinessConnectionsRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.BusinessRegistrationVerificationResultsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNTS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_IDENTITIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_OCR_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.BUSINESS_REGISTRATION_VERIFICATION_RESULTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_DOCUMENT_VERSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIPS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_POSITIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_REGISTRATION_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.impl.DSL
import org.postgresql.util.PSQLException
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.UUID

/** 공식 확인 결과로 새 회사를 만들거나 기존 미인증 회사를 인증하는 DB 작업 순서를 조정한다. */
@Repository
class CompanyRegistrationPersistenceAdapter(
    private val dsl: DSLContext,
    private val profilePromotionCoordinator: CompanyRegistrationProfilePromotionCoordinator,
    private val initialMembershipWriter: InitialCompanyAdminMembershipWriter,
    private val unverifiedCompanyVerificationWriter: UnverifiedCompanyVerificationWriter,
    private val mergeProposalWriter: CompanyMergeProposalWriter,
    private val conflictWriter: CompanyRegistrationConflictWriter,
    private val conflictFactReader: CompanyRegistrationConflictFactReader,
    private val primaryConfirmationWriter: CompanyIndustryPrimaryConfirmationWriter,
    private val regionCandidateReader: CompanyRegionAddressCandidateReader,
    private val businessNumberCorrectionWriter: CompanyBusinessNumberCorrectionWriter,
    private val automaticIndustryInvalidationWriter: CompanyAutomaticIndustryInvalidationWriter,
    private val automaticG2bInvalidationWriter: CompanyAutomaticG2bProfileInvalidationWriter,
    private val performanceDetachmentWriter: CompanyProcurementPerformanceDetachmentWriter,
    private val proposalInvalidationWriter: CompanyProfileProposalInvalidationWriter,
    private val activeAdminRefreshCancellationWriter: CompanyActiveAdminRefreshCancellationWriter,
    private val correctionTargetReconciliationCoordinator: CorrectionTargetProfileReconciliationCoordinator,
    private val correctionSelectedIndustryMembershipWriter: CorrectionSelectedIndustryMembershipWriter,
) : CompanyRegistrationPersistencePort {
    private val conflictResolutionPolicy = CompanyRegistrationConflictResolutionPolicy()
    private val addressRegionSelectionPolicy = CompanyAddressRegionSelectionPolicy()
    private val requestDigestPolicy = CompanyRegistrationRequestDigestPolicy()

    /** 예상 가능한 충돌은 DB 작업 전체를 되돌린 뒤 호출자가 처리할 수 있는 결과로 바꾼다. */
    override fun register(command: RegisterVerifiedCompanyPersistenceCommand): CompanyRegistrationPersistenceOutcome =
        try {
            dsl.transactionResult { configuration -> register(DSL.using(configuration), command) }
        } catch (exception: RegistrationOutcomeException) {
            exception.outcome
        } catch (exception: DataIntegrityViolationException) {
            mapConstraintViolation(exception)
        } catch (exception: DataAccessException) {
            mapConstraintViolation(exception)
        }

    /** 계정·요청·사업자번호를 잠근 동일 transaction에서 회사 생성 또는 본인 회사 인증과 연결·문서·멱등 결과를 확정한다. */
    private fun register(
        tx: DSLContext,
        command: RegisterVerifiedCompanyPersistenceCommand,
    ): CompanyRegistrationPersistenceOutcome.Registered {
        // 계정과 멱등 결과를 먼저 잠가 같은 사용자의 등록 요청을 한 줄로 처리한다.
        val accountStatus = tx.lockAccountStatus(command.accountId) ?: abort(CompanyRegistrationPersistenceOutcome.AccountNotActive)
        if (accountStatus != AccountStatus.ACTIVE.name) abort(CompanyRegistrationPersistenceOutcome.AccountNotActive)

        tx.findRegistrationRequest(command.accountId, command.idempotencyKey)?.let { request ->
            if (!tx.matches(request, command)) abort(CompanyRegistrationPersistenceOutcome.IdempotencyConflict)
            val membershipId =
                required(
                    request[COMPANY_REGISTRATION_REQUESTS.MEMBERSHIP_ID],
                    "등록 결과 membership ID가 없습니다.",
                )
            val position = tx.loadRegistrationPosition(membershipId)
            return CompanyRegistrationPersistenceOutcome.Registered(
                companyId = required(request[COMPANY_REGISTRATION_REQUESTS.COMPANY_ID], "등록 결과 회사 ID가 없습니다."),
                membershipId = membershipId,
                positionId = position.id,
                positionName = position.name,
                representative = position.representative,
                replayed = true,
                permissions = tx.loadMembershipPermissions(membershipId),
                registrationMode = request.registrationMode(),
                conflict =
                    request[COMPANY_REGISTRATION_REQUESTS.CONFLICT_CASE_ID]?.let { caseId ->
                        conflictWriter.loadCase(tx, caseId)
                    },
            )
        }

        // 증명서 번호를 예비 확인한 뒤 같은 번호 등록과 현재 미인증 회사 번호 정정 경로를 나눈다.
        val previewBusinessNumber = tx.findProposalBusinessNumber(command)
        val registeredAt = tx.databaseNow()
        resolveCorrectionPreflight(tx, command, previewBusinessNumber)?.let { correction ->
            if (command.industries != null) abort(CompanyRegistrationPersistenceOutcome.StateConflict)
            return registerCorrection(tx, command, correction, previewBusinessNumber, registeredAt)
        }
        val identity = tx.lockUnverifiedIdentity(previewBusinessNumber, registeredAt)
        val registrationPlan =
            resolveRegistrationPlan(
                tx = tx,
                command = command,
                unverifiedCompanyId = identity.unverifiedCompanyId,
                businessNumber = previewBusinessNumber,
            )

        // 소속과 문서 관리 권한을 잠금 안에서 확인한 뒤, 업종을 직접 고른 경우에만 정보 편집 권한도 요구한다.
        if (
            registrationPlan is RegistrationPlan.ReuseAsMember &&
            command.industries != null &&
            CompanyPermission.COMPANY_INFORMATION_EDIT !in registrationPlan.company.permissions
        ) {
            abort(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
        }

        // identity 다음에 공식 제안과 문서를 잠그고 예비 확인한 사업자번호가 그대로인지 다시 검사한다.
        val proposal = tx.lockOwnedProposal(command) ?: abort(CompanyRegistrationPersistenceOutcome.NotFound)
        val current = tx.requireCurrentProposal(proposal, command)
        if (current.identity.businessNumber != previewBusinessNumber) {
            abort(CompanyRegistrationPersistenceOutcome.StateConflict)
        }
        val regionId = tx.resolveRegion(current.confirmedProfile.baseAddress, registeredAt.toLocalDate())

        tx.findUploaderActiveBusinessNumber(command.accountId)?.let { activeBusinessNumber ->
            if (activeBusinessNumber != current.identity.businessNumber.value) {
                abort(CompanyRegistrationPersistenceOutcome.ActiveConnectionBusinessNumberConflict)
            }
        }

        val selectedIndustry = tx.lockAndResolvePrimaryIndustry(proposal.result, command)
        val lockedConnections = tx.lockAffectedConnections(command.accountId, current.identity.businessNumber)
        val terminalConnections = classifyConnections(lockedConnections, command.accountId, current.identity.businessNumber)
        // 사업자번호 조회로 시작한 경우에만 완료된 회사정보 보강 결과를 옮긴다.
        // 증명서 업로드로 시작한 경우에는 별도 보강 작업이 없으므로 확인된 증명서 정보만으로 회사를 만든다.
        val lockedPromotion =
            if (registrationPlan is RegistrationPlan.CreateVerified) {
                terminalConnections.claimedConnectionId?.let { connectionId ->
                    profilePromotionCoordinator.lockAndValidate(
                        tx = tx,
                        uploaderConnectionId = connectionId,
                        uploaderAccountId = command.accountId,
                        competingConnectionIds = terminalConnections.clearedConnectionIds,
                    ) ?: abort(CompanyRegistrationPersistenceOutcome.SignupEnrichmentNotReady)
                }
            } else {
                null
            }
        val lockedConversionRuns =
            if (registrationPlan !is RegistrationPlan.CreateVerified) {
                profilePromotionCoordinator.lockForConversion(tx, terminalConnections.allConnectionIds)
            } else {
                emptyList()
            }
        val lockedJobIds = tx.lockLegacyEnrichmentJobs(terminalConnections.allConnectionIds)

        // 선택에 따라 새 기준 회사를 만들거나 기존 회사 ID를 인증 상태로 바꾼 뒤 검토 주체를 확정한다.
        val result =
            when (registrationPlan) {
                is RegistrationPlan.CreateVerified ->
                    tx.createVerifiedCompanyResult(
                        command = command,
                        identity = current.identity,
                        confirmedProfile = current.confirmedProfile,
                        regionId = regionId,
                        selectedIndustry = selectedIndustry,
                        lockedPromotion = lockedPromotion,
                        sourceCompanyId = registrationPlan.sourceCompanyId,
                        proposeMerge = registrationPlan.proposeMerge,
                        registeredAt = registeredAt,
                    )
                is RegistrationPlan.ReuseAsMember ->
                    tx.convertExistingCompanyResult(
                        command = command,
                        identity = current.identity,
                        confirmedProfile = current.confirmedProfile,
                        regionId = regionId,
                        selectedIndustry = selectedIndustry,
                        existingMembership = registrationPlan.company,
                        lockedConversionRuns = lockedConversionRuns,
                        registeredAt = registeredAt,
                    )
            }

        // 문서와 identity, connection, 멱등 결과는 두 방식 모두 같은 순서와 같은 DB 시각으로 마무리한다.
        tx.attachDocument(command, result.companyId, registeredAt)
        tx.verifyDocumentVersion(command, registeredAt)
        tx.verifyIdentity(
            current.identity.businessNumber,
            result.companyId,
            command.versionId,
            result.mode,
            result.conflict?.takeIf { it.type == CompanyMergeCaseType.CROSS_COMPANY }?.sourceCompanyId,
            registeredAt,
        )
        tx.terminateConnections(
            terminal = terminalConnections,
            lockedJobIds = lockedJobIds,
            uploaderAccountId = command.accountId,
            businessNumber = current.identity.businessNumber,
            registeredAt = registeredAt,
        )
        tx.insertRegistrationRequest(
            command,
            current.identity.businessNumber,
            selectedIndustry,
            result.companyId,
            result.membershipId,
            result.mode,
            result.conflict?.caseId,
            registeredAt,
        )

        return CompanyRegistrationPersistenceOutcome.Registered(
            companyId = result.companyId,
            membershipId = result.membershipId,
            replayed = false,
            positionId = result.positionId,
            positionName = result.positionName,
            representative = result.representative,
            permissions = result.permissions,
            registrationMode = result.mode,
            conflict = result.conflict,
        )
    }

    /** 현재 회사와 증명서 번호를 비교해 기존 등록 경로와 번호 정정 경로를 분리한다. */
    private fun resolveCorrectionPreflight(
        tx: DSLContext,
        command: RegisterVerifiedCompanyPersistenceCommand,
        targetBusinessNumber: BusinessNumber,
    ): CorrectionRegistrationPreflight? {
        val current = tx.findCurrentRegistrationCompany(command.accountId)
        val position = command.positionSelection
        if (
            position is CompanyRegistrationPosition.KeepCurrent &&
            (current?.companyId != position.companyId || current.businessNumber != targetBusinessNumber)
        ) {
            abort(CompanyRegistrationPersistenceOutcome.StateConflict)
        }
        if (current?.verificationStatus == VERIFIED_COMPANY_STATUS) {
            abort(CompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany)
        }
        if (command.conflictChoice != null && command.businessNumberCorrectionChoice != null) {
            abort(CompanyRegistrationPersistenceOutcome.RegistrationChoicesMutuallyExclusive)
        }
        val correctionChoice = command.businessNumberCorrectionChoice
        if (current == null) {
            if (correctionChoice != null) abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceNotAllowed)
            return null
        }
        if (current.businessNumber == targetBusinessNumber) {
            if (correctionChoice != null) abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceNotAllowed)
            return null
        }
        if (tx.hasRegistrationHistory(current.companyId)) {
            abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)
        }
        if (correctionChoice == null) {
            abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceRequired)
        }
        if (correctionChoice != CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED) {
            abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionChoiceNotAllowed)
        }
        return CorrectionRegistrationPreflight(current.companyId, current.businessNumber, current.preferredBidNoticeAmountRange)
    }

    /** 번호 이동부터 기존 회사 인증과 등록 결과 저장까지 하나의 거래에서 수행한다. */
    private fun registerCorrection(
        tx: DSLContext,
        command: RegisterVerifiedCompanyPersistenceCommand,
        correction: CorrectionRegistrationPreflight,
        targetBusinessNumber: BusinessNumber,
        registeredAt: OffsetDateTime,
    ): CompanyRegistrationPersistenceOutcome.Registered {
        // 먼저 두 번호와 현재 회사를 잠가 번호를 옮기고, 같은 회사의 소속과 문서관리 권한을 다시 확인한다.
        when (
            businessNumberCorrectionWriter.correct(
                tx,
                correction.companyId,
                correction.oldBusinessNumber,
                targetBusinessNumber,
                registeredAt,
            )
        ) {
            CompanyBusinessNumberCorrectionWriteOutcome.Corrected -> Unit
            CompanyBusinessNumberCorrectionWriteOutcome.TargetAlreadyVerified ->
                abort(CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified)
            CompanyBusinessNumberCorrectionWriteOutcome.OldIdentityOwnershipChanged,
            CompanyBusinessNumberCorrectionWriteOutcome.TargetOwnedByAnotherUnverifiedCompany,
            CompanyBusinessNumberCorrectionWriteOutcome.CompanyStateChanged,
            CompanyBusinessNumberCorrectionWriteOutcome.MergeHistoryExists,
            -> abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)
        }
        val existingMembership =
            when (
                val locked =
                    unverifiedCompanyVerificationWriter.lock(
                        tx,
                        correction.companyId,
                        command.accountId,
                        targetBusinessNumber,
                    )
            ) {
                is ExistingUnverifiedCompanyLockResult.Ready -> locked.company
                ExistingUnverifiedCompanyLockResult.MembershipMissing,
                ExistingUnverifiedCompanyLockResult.PermissionDenied,
                -> abort(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
                ExistingUnverifiedCompanyLockResult.StateConflict ->
                    abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)
            }

        // 이어서 증명서와 정정 대상 연결, 완료된 가입 수집 작업을 잠가 예비 확인한 번호가 그대로인지 재검사한다.
        val proposal = tx.lockOwnedProposal(command) ?: abort(CompanyRegistrationPersistenceOutcome.NotFound)
        val current = tx.requireCurrentProposal(proposal, command)
        if (current.identity.businessNumber != targetBusinessNumber) {
            abort(CompanyRegistrationPersistenceOutcome.StateConflict)
        }
        val regionId = tx.resolveRegion(current.confirmedProfile.baseAddress, registeredAt.toLocalDate())
        val selectedIndustry = tx.lockAndResolvePrimaryIndustry(proposal.result, command)
        val lockedConnections = tx.lockAffectedConnections(command.accountId, targetBusinessNumber)
        val terminalConnections = classifyConnections(lockedConnections, command.accountId, targetBusinessNumber)
        // 정정 대상 연결이 전혀 없으면 증명서만으로 인증하고, 연결이 있으면 완료된 가입 조회를 잠가 확인한다.
        val lockedPromotion =
            if (terminalConnections.allConnectionIds.isEmpty()) {
                null
            } else {
                profilePromotionCoordinator.lockAndValidate(
                    tx = tx,
                    uploaderConnectionId = terminalConnections.claimedConnectionId,
                    uploaderAccountId = command.accountId,
                    competingConnectionIds = terminalConnections.clearedConnectionIds,
                ) ?: abort(CompanyRegistrationPersistenceOutcome.SignupEnrichmentNotReady)
            }
        val lockedJobIds = tx.lockLegacyEnrichmentJobs(terminalConnections.allConnectionIds)

        // 먼저 진행 중인 관리자 조회를 끝내 새 결과가 들어오지 못하게 한 뒤 기존 번호의 자동 정보를 정리한다.
        activeAdminRefreshCancellationWriter.cancel(tx, correction.companyId, registeredAt)
        automaticIndustryInvalidationWriter.invalidate(tx, correction.companyId, registeredAt)
        automaticG2bInvalidationWriter.invalidate(tx, correction.companyId, registeredAt)
        performanceDetachmentWriter.detachCurrent(tx, correction.companyId, registeredAt)
        proposalInvalidationWriter.invalidatePending(tx, correction.companyId, registeredAt)
        lockedPromotion?.let { promotion ->
            val verifiedTarget = VerifiedCorrectionTargetBusinessNumber.fromLockedRegistrationEvidence(targetBusinessNumber)
            correctionTargetReconciliationCoordinator.reconcile(
                tx,
                promotion,
                verifiedTarget,
                correction.companyId,
                registeredAt,
            )
        }
        // 나라장터 업종은 유지하고 사용자가 고른 새 업종만 같은 목록에 더한다.
        correctionSelectedIndustryMembershipWriter.addIfAbsent(
            tx,
            correction.companyId,
            selectedIndustry.industryId,
            command.accountId,
            registeredAt,
        )
        lockedPromotion?.let { promotion ->
            profilePromotionCoordinator.cancelForConversion(tx, promotion.competingRuns, registeredAt)
        }

        val verified =
            unverifiedCompanyVerificationWriter.verify(
                tx = tx,
                companyId = correction.companyId,
                businessNumber = targetBusinessNumber,
                representativeName = current.identity.representativeName,
                openingDate = current.identity.openingDate,
                confirmedProfile = current.confirmedProfile,
                regionId = regionId,
                preferredBidNoticeAmountRange = correction.preferredBidNoticeAmountRange,
                versionId = command.versionId,
                verifiedAt = registeredAt,
            )
        if (!verified) abort(CompanyRegistrationPersistenceOutcome.BusinessNumberCorrectionConflict)

        // 마지막으로 문서와 새 번호 식별정보, 연결, 등록 결과를 기존 회사 ID와 소속에 묶어 마무리한다.
        tx.attachDocument(command, correction.companyId, registeredAt)
        tx.verifyDocumentVersion(command, registeredAt)
        tx.verifyIdentity(
            targetBusinessNumber,
            correction.companyId,
            command.versionId,
            CompanyRegistrationMode.CONVERTED,
            null,
            registeredAt,
        )
        tx.terminateConnections(
            terminalConnections,
            lockedJobIds,
            command.accountId,
            targetBusinessNumber,
            registeredAt,
        )
        tx.insertRegistrationRequest(
            command,
            targetBusinessNumber,
            selectedIndustry,
            correction.companyId,
            existingMembership.membershipId,
            CompanyRegistrationMode.CONVERTED,
            null,
            registeredAt,
        )
        return CompanyRegistrationPersistenceOutcome.Registered(
            companyId = correction.companyId,
            membershipId = existingMembership.membershipId,
            replayed = false,
            positionId = existingMembership.positionId,
            positionName = existingMembership.positionName,
            representative = existingMembership.representative,
            permissions = existingMembership.permissions,
            registrationMode = CompanyRegistrationMode.CONVERTED,
        )
    }

    private fun DSLContext.findCurrentRegistrationCompany(accountId: Long): CurrentRegistrationCompany? {
        val record =
            select(
                COMPANIES.ID,
                COMPANIES.BUSINESS_NUMBER,
                COMPANIES.VERIFICATION_STATUS,
                COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE,
            ).from(COMPANY_MEMBERSHIPS)
                .join(COMPANIES)
                .on(COMPANIES.ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .where(COMPANY_MEMBERSHIPS.ACCOUNT_ID.eq(accountId))
                .and(COMPANY_MEMBERSHIPS.STATUS.eq("ACTIVE"))
                .and(COMPANIES.DELETED_AT.isNull)
                .fetchOne() ?: return null
        return CurrentRegistrationCompany(
            companyId = required(record[COMPANIES.ID], "현재 회사 ID가 없습니다."),
            businessNumber = verifiedBusinessNumber(record[COMPANIES.BUSINESS_NUMBER]),
            verificationStatus = required(record[COMPANIES.VERIFICATION_STATUS], "현재 회사 인증 상태가 없습니다."),
            preferredBidNoticeAmountRange =
                record[COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE]?.let { stored ->
                    runCatching {
                        PreferredBidNoticeAmountRange
                            .valueOf(stored)
                    }.getOrElse { persistenceError("현재 회사의 희망 공고 금액대가 올바르지 않습니다.") }
                },
        )
    }

    /** 순수 정책으로 경로를 고른 뒤 필요한 회사·소속 잠금만 각 persistence writer에 맡긴다. */
    private fun resolveRegistrationPlan(
        tx: DSLContext,
        command: RegisterVerifiedCompanyPersistenceCommand,
        unverifiedCompanyId: Long?,
        businessNumber: BusinessNumber,
    ): RegistrationPlan {
        val resolution =
            conflictResolutionPolicy.resolve(
                unverifiedCompanyId = unverifiedCompanyId,
                activeMembershipCompanyId = conflictFactReader.findActiveMembershipCompanyId(tx, command.accountId),
                choice = command.conflictChoice,
            )
        // 조회 후 소속이 바뀌면 REUSE_EXISTING이 외부인의 통합 제안으로 해석될 수 있다.
        val position = command.positionSelection
        if (
            position is CompanyRegistrationPosition.KeepCurrent &&
            resolution != CompanyRegistrationConflictResolution.ReuseAsMember(position.companyId)
        ) {
            abort(CompanyRegistrationPersistenceOutcome.StateConflict)
        }
        return when (resolution) {
            is CompanyRegistrationConflictResolution.CreateVerified -> {
                resolution.sourceCompanyId?.let { sourceCompanyId ->
                    if (!conflictWriter.lockUnverifiedCompany(tx, sourceCompanyId, businessNumber)) {
                        abort(CompanyRegistrationPersistenceOutcome.StateConflict)
                    }
                }
                RegistrationPlan.CreateVerified(resolution.sourceCompanyId, resolution.proposeMerge)
            }
            is CompanyRegistrationConflictResolution.ReuseAsMember ->
                when (
                    val locked =
                        unverifiedCompanyVerificationWriter.lock(
                            tx = tx,
                            companyId = resolution.companyId,
                            accountId = command.accountId,
                            businessNumber = businessNumber,
                        )
                ) {
                    is ExistingUnverifiedCompanyLockResult.Ready -> RegistrationPlan.ReuseAsMember(locked.company)
                    ExistingUnverifiedCompanyLockResult.MembershipMissing -> {
                        // 현재 회사 인증은 요청에서 지정한 소속이 잠금 시점에도 유지되어야 한다.
                        if (position is CompanyRegistrationPosition.KeepCurrent) {
                            abort(CompanyRegistrationPersistenceOutcome.StateConflict)
                        }
                        abort(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
                    }
                    ExistingUnverifiedCompanyLockResult.PermissionDenied ->
                        abort(CompanyRegistrationPersistenceOutcome.VerificationPermissionDenied)
                    ExistingUnverifiedCompanyLockResult.StateConflict ->
                        abort(CompanyRegistrationPersistenceOutcome.StateConflict)
                }
            is CompanyRegistrationConflictResolution.Failure ->
                abort(
                    when (resolution.reason) {
                        CompanyRegistrationConflictResolutionFailure.CHOICE_REQUIRED ->
                            CompanyRegistrationPersistenceOutcome.ConflictChoiceRequired
                        CompanyRegistrationConflictResolutionFailure.CHOICE_NOT_ALLOWED ->
                            CompanyRegistrationPersistenceOutcome.ConflictChoiceNotAllowed
                        CompanyRegistrationConflictResolutionFailure.ACCOUNT_ALREADY_HAS_COMPANY ->
                            CompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany
                    },
                )
        }
    }

    /**
     * 새 기준 회사와 최초 관리자를 만들고 sourceCompanyId가 있으면 기존 회사를 보호 사건으로 연결한다.
     * proposeMerge가 true면 같은 transaction에 최초 제안·응답 기한·알림까지 저장한다. false는 기존 신청 대기다.
     */
    private fun DSLContext.createVerifiedCompanyResult(
        command: RegisterVerifiedCompanyPersistenceCommand,
        identity: OfficialIdentity,
        confirmedProfile: CompanyRegistrationConfirmedProfile,
        regionId: Long?,
        selectedIndustry: ResolvedPrimaryIndustry,
        lockedPromotion: LockedCompanyRegistrationProfilePromotion?,
        sourceCompanyId: Long?,
        proposeMerge: Boolean,
        registeredAt: OffsetDateTime,
    ): RegistrationWriteResult {
        val selected =
            command.positionSelection as? CompanyRegistrationPositionSelection
                ?: abort(CompanyRegistrationPersistenceOutcome.StateConflict)
        val companyId = insertVerifiedCompany(command, identity, confirmedProfile, regionId, registeredAt)
        val membership =
            initialMembershipWriter.insert(
                tx = this,
                accountId = command.accountId,
                companyId = companyId,
                positionSelection = selected,
                now = registeredAt,
            )
        if (lockedPromotion == null) {
            confirmSelectedIndustries(companyId, selectedIndustry, command.accountId, registeredAt)
        } else {
            profilePromotionCoordinator.promote(
                tx = this,
                locked = lockedPromotion,
                accountId = command.accountId,
                companyId = companyId,
                businessNumber = identity.businessNumber.value,
                primaryIndustryId = selectedIndustry.industryId,
                now = registeredAt,
                selectedIndustryIds = selectedIndustry.selectedIds,
            )
        }
        val conflict =
            sourceCompanyId?.let {
                val createdCase =
                    conflictWriter.createCase(
                        tx = this,
                        businessNumber = identity.businessNumber,
                        type = CompanyMergeCaseType.CROSS_COMPANY,
                        verifiedCompanyId = companyId,
                        sourceCompanyId = it,
                        initiatedByAccountId = command.accountId,
                        initiatorMembershipId = membership.membershipId,
                        decisionDueAt =
                            command.conflictProtectionDueAt
                                ?: abort(CompanyRegistrationPersistenceOutcome.StateConflict),
                        now = registeredAt,
                    )
                if (proposeMerge) {
                    val revision =
                        mergeProposalWriter.proposeDuringRegistration(
                            this,
                            createdCase.caseId,
                            companyId,
                            command.accountId,
                            registeredAt,
                        )
                    createdCase.copy(revision = revision)
                } else {
                    createdCase
                }
            }
        return RegistrationWriteResult(
            companyId = companyId,
            membershipId = membership.membershipId,
            positionId = membership.position.id,
            positionName = membership.position.name,
            representative = membership.position.representative,
            permissions = membership.permissions,
            mode = CompanyRegistrationMode.CREATED,
            conflict = conflict,
        )
    }

    /** 기존 실적과 업종 근거를 보존하기 위해 주력만 전환하고, 선택한 다른 업종은 없을 때만 추가한다. */
    private fun DSLContext.confirmSelectedIndustries(
        companyId: Long,
        selectedIndustry: ResolvedPrimaryIndustry,
        accountId: Long,
        registeredAt: OffsetDateTime,
    ) {
        primaryConfirmationWriter.confirm(this, companyId, selectedIndustry.industryId, accountId, registeredAt)
        selectedIndustry.selectedIds?.forEach { id ->
            if (id != selectedIndustry.industryId) {
                correctionSelectedIndustryMembershipWriter.addIfAbsent(this, companyId, id, accountId, registeredAt)
            }
        }
    }

    /** 회사 잠금 아래에서 개인 공고 필터에 반영할 기존 활성 업종과 이번에 확정할 업종을 중복 없이 센다. */
    private fun DSLContext.validateResultingIndustryCount(
        companyId: Long,
        selectedIndustry: ResolvedPrimaryIndustry,
    ) {
        val existingIds =
            select(INDUSTRIES.ID)
                .from(COMPANY_INDUSTRIES)
                .join(INDUSTRIES)
                .on(INDUSTRIES.ID.eq(COMPANY_INDUSTRIES.INDUSTRY_ID))
                .where(COMPANY_INDUSTRIES.COMPANY_ID.eq(companyId))
                .and(COMPANY_INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.IS_ACTIVE.isTrue)
                .and(INDUSTRIES.DELETED_AT.isNull)
                .and(INDUSTRIES.CODE.isNotNull)
                .fetchSet(INDUSTRIES.ID)
        val selectedIds = selectedIndustry.selectedIds ?: setOf(selectedIndustry.industryId)
        if ((existingIds + selectedIds).size > CompanyBasicInformationEdit.MAX_INDUSTRY_CODES) {
            abort(CompanyRegistrationPersistenceOutcome.IndustryLimitExceeded)
        }
    }

    /** 현재 미인증 회사의 적격 구성원이 자신의 회사 ID·소속·권한을 보존한 채 인증한다. */
    private fun DSLContext.convertExistingCompanyResult(
        command: RegisterVerifiedCompanyPersistenceCommand,
        identity: OfficialIdentity,
        confirmedProfile: CompanyRegistrationConfirmedProfile,
        regionId: Long?,
        selectedIndustry: ResolvedPrimaryIndustry,
        existingMembership: ExistingUnverifiedCompany,
        lockedConversionRuns: List<LockedSignupProfileRun>,
        registeredAt: OffsetDateTime,
        companyId: Long = existingMembership.companyId,
    ): RegistrationWriteResult {
        validateResultingIndustryCount(companyId, selectedIndustry)
        val verified =
            unverifiedCompanyVerificationWriter.verify(
                tx = this,
                companyId = companyId,
                businessNumber = identity.businessNumber,
                representativeName = identity.representativeName,
                openingDate = identity.openingDate,
                confirmedProfile = confirmedProfile,
                regionId = regionId,
                preferredBidNoticeAmountRange = command.preferredBidNoticeAmountRange,
                versionId = command.versionId,
                verifiedAt = registeredAt,
            )
        if (!verified) abort(CompanyRegistrationPersistenceOutcome.StateConflict)
        confirmSelectedIndustries(companyId, selectedIndustry, command.accountId, registeredAt)
        profilePromotionCoordinator.cancelForConversion(this, lockedConversionRuns, registeredAt)
        val membership =
            InitialCompanyAdminMembership(
                membershipId = existingMembership.membershipId,
                position =
                    InitialCompanyPosition(
                        existingMembership.positionId,
                        existingMembership.positionName,
                        existingMembership.representative,
                    ),
                permissions = existingMembership.permissions,
            )
        return RegistrationWriteResult(
            companyId = companyId,
            membershipId = membership.membershipId,
            positionId = membership.position.id,
            positionName = membership.position.name,
            representative = membership.position.representative,
            permissions = membership.permissions,
            mode = CompanyRegistrationMode.CONVERTED,
            conflict = null,
        )
    }

    private fun DSLContext.lockAccountStatus(accountId: Long): String? =
        select(ACCOUNTS.STATUS)
            .from(ACCOUNTS)
            .where(ACCOUNTS.ID.eq(accountId))
            .and(ACCOUNTS.DELETED_AT.isNull)
            .forUpdate()
            .fetchOne(ACCOUNTS.STATUS)

    private fun DSLContext.findRegistrationRequest(
        accountId: Long,
        idempotencyKey: UUID,
    ): Record? =
        selectFrom(COMPANY_REGISTRATION_REQUESTS)
            .where(COMPANY_REGISTRATION_REQUESTS.ACCOUNT_ID.eq(accountId))
            .and(COMPANY_REGISTRATION_REQUESTS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .fetchOne()

    /** 구조 식별자가 같으면 현재 digest를 우선 확인하고 rollout 이전 v3/v4 성공 row만 저장 profile로 재구성한다. */
    private fun DSLContext.matches(
        request: Record,
        command: RegisterVerifiedCompanyPersistenceCommand,
    ): Boolean {
        if (
            request[COMPANY_REGISTRATION_REQUESTS.PROPOSAL_ID] != command.proposalId.value ||
            request[COMPANY_REGISTRATION_REQUESTS.PROPOSAL_REVISION] != command.proposalRevision.value ||
            request[COMPANY_REGISTRATION_REQUESTS.DOCUMENT_ID] != command.documentId ||
            request[COMPANY_REGISTRATION_REQUESTS.VERSION_ID] != command.versionId
        ) {
            return false
        }
        val storedDigest = request[COMPANY_REGISTRATION_REQUESTS.REQUEST_DIGEST]?.trim() ?: return false
        if (storedDigest == command.requestDigest.value) return true
        // 예전 등록 요청은 항상 직급을 직접 선택했고 번호 정정, 수기 값과 업종 목록은 없었다.
        if (command.positionSelection !is CompanyRegistrationPositionSelection) return false
        if (command.businessNumberCorrectionChoice != null || command.manualProfileIncluded || command.industries != null) return false

        val companyId = request[COMPANY_REGISTRATION_REQUESTS.COMPANY_ID] ?: return false
        val profileRecord =
            select(COMPANIES.COMPANY_NAME, COMPANIES.BASE_ADDRESS, COMPANIES.DETAIL_ADDRESS)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .fetchOne() ?: return false
        val legacyProfile =
            runCatching {
                CompanyRegistrationConfirmedProfile(
                    companyName = profileRecord[COMPANIES.COMPANY_NAME] ?: return false,
                    baseAddress = profileRecord[COMPANIES.BASE_ADDRESS],
                    detailAddress = profileRecord[COMPANIES.DETAIL_ADDRESS],
                    telephoneNumber = command.telephoneNumber,
                )
            }.getOrNull() ?: return false
        return storedDigest ==
            requestDigestPolicy
                .legacyDigest(
                    proposalId = command.proposalId,
                    proposalRevision = command.proposalRevision,
                    documentId = command.documentId,
                    versionId = command.versionId,
                    confirmedProfile = legacyProfile,
                    primaryIndustryCode = command.requestedPrimaryIndustryCode,
                    preferredBidNoticeAmountRange = command.preferredBidNoticeAmountRange,
                    positionSelection = command.positionSelection,
                    conflictChoice = command.conflictChoice,
                ).value
    }

    private fun Record.registrationMode(): CompanyRegistrationMode =
        runCatching {
            CompanyRegistrationMode.valueOf(
                required(this[COMPANY_REGISTRATION_REQUESTS.REGISTRATION_MODE], "등록 결과 방식을 찾을 수 없습니다."),
            )
        }.getOrElse { persistenceError("등록 결과 방식이 올바르지 않습니다.") }

    private fun DSLContext.loadMembershipPermissions(membershipId: Long): CompanyPermissionSet =
        CompanyPermissionSet.fromCodes(
            select(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                .from(COMPANY_MEMBERSHIP_PERMISSIONS)
                .where(COMPANY_MEMBERSHIP_PERMISSIONS.MEMBERSHIP_ID.eq(membershipId))
                .orderBy(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                .fetch(COMPANY_MEMBERSHIP_PERMISSIONS.PERMISSION_CODE)
                .filterNotNull(),
        )

    /** identity 잠금 전에 proposal 소유권과 OCR 사업자번호만 읽고, 잠근 뒤 같은 값인지 다시 확인한다. */
    private fun DSLContext.findProposalBusinessNumber(command: RegisterVerifiedCompanyPersistenceCommand): BusinessNumber {
        val preview =
            select(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OCR_RESULT_ID,
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID,
            ).from(BUSINESS_REGISTRATION_VERIFICATION_RESULTS)
                .join(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID))
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .where(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID.eq(command.proposalId.value))
                .and(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                .and(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                .and(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(command.accountId))
                .fetchOne()
                ?: abort(CompanyRegistrationPersistenceOutcome.NotFound)
        val ocrResultId =
            preview[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.OCR_RESULT_ID]
                ?: abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        val versionId =
            preview[BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID]
                ?: abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        val businessNumber =
            select(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED)
                .from(BUSINESS_REGISTRATION_OCR_RESULTS)
                .where(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(ocrResultId))
                .and(BUSINESS_REGISTRATION_OCR_RESULTS.VERSION_ID.eq(versionId))
                .fetchOne(BUSINESS_REGISTRATION_OCR_RESULTS.BUSINESS_NUMBER_NORMALIZED)
                ?: abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        return verifiedBusinessNumber(businessNumber)
    }

    /** result·version·document만 잠그며 job/OCR 누락은 이후 NOT_READY로 분류한다. */
    private fun DSLContext.lockOwnedProposal(command: RegisterVerifiedCompanyPersistenceCommand): LockedProposal? {
        val record =
            select(
                BUSINESS_REGISTRATION_VERIFICATION_RESULTS.asterisk(),
                COMPANY_DOCUMENT_VERSIONS.ID,
                COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID,
                COMPANY_DOCUMENT_VERSIONS.STATUS,
                COMPANY_DOCUMENTS.ID,
                COMPANY_DOCUMENTS.COMPANY_ID,
                COMPANY_DOCUMENTS.CURRENT_VERSION_ID,
            ).from(BUSINESS_REGISTRATION_VERIFICATION_RESULTS)
                .join(COMPANY_DOCUMENT_VERSIONS)
                .on(COMPANY_DOCUMENT_VERSIONS.ID.eq(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.VERSION_ID))
                .join(COMPANY_DOCUMENTS)
                .on(COMPANY_DOCUMENTS.ID.eq(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID))
                .where(BUSINESS_REGISTRATION_VERIFICATION_RESULTS.ID.eq(command.proposalId.value))
                .and(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                .and(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(command.accountId))
                .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne()
                ?: return null
        return LockedProposal(
            result = record.into(BUSINESS_REGISTRATION_VERIFICATION_RESULTS),
            versionId = required(record[COMPANY_DOCUMENT_VERSIONS.ID], "잠근 문서 version ID가 없습니다."),
            versionDocumentId =
                required(record[COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID], "잠근 문서 version의 document ID가 없습니다."),
            versionStatus = required(record[COMPANY_DOCUMENT_VERSIONS.STATUS], "잠근 문서 version 상태가 없습니다."),
            documentId = required(record[COMPANY_DOCUMENTS.ID], "잠근 문서 ID가 없습니다."),
            documentCompanyId = record[COMPANY_DOCUMENTS.COMPANY_ID],
            currentVersionId = required(record[COMPANY_DOCUMENTS.CURRENT_VERSION_ID], "현재 문서 version ID가 없습니다."),
        )
    }

    private fun DSLContext.requireCurrentProposal(
        proposal: LockedProposal,
        command: RegisterVerifiedCompanyPersistenceCommand,
    ): CurrentProposal {
        val result = proposal.result
        val resultVersionId = required(result.versionId, "제안 version ID가 없습니다.")
        val resultRevision = result.proposalRevision
        if (resultRevision != command.proposalRevision.value) {
            abort(CompanyRegistrationPersistenceOutcome.ProposalRevisionConflict)
        }
        if (
            resultRevision < 1 ||
            resultVersionId != command.versionId ||
            proposal.versionId != resultVersionId ||
            proposal.currentVersionId != resultVersionId ||
            proposal.versionDocumentId != proposal.documentId ||
            proposal.versionStatus != CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED.name ||
            proposal.documentCompanyId != null ||
            result.outcome != ACCEPTED_OUTCOME ||
            result.ntsAuthenticityStatus != MATCHED_AUTHENTICITY ||
            result.ntsBusinessStatus != ACTIVE_BUSINESS_STATUS ||
            result.naraLookupStatus !in CURRENT_NARA_STATUSES ||
            (result.primaryIndustryId == null) != (result.primaryNaraIndustryCode == null)
        ) {
            abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        }

        val verificationJobId = required(result.verificationJobId, "제안 검증 job ID가 없습니다.")
        val ocrResultId = required(result.ocrResultId, "제안 OCR 결과 ID가 없습니다.")
        val resultDigest = required(result.resultDigest, "제안 결과 digest가 없습니다.")
        val job =
            selectFrom(BUSINESS_REGISTRATION_VERIFICATION_JOBS)
                .where(BUSINESS_REGISTRATION_VERIFICATION_JOBS.ID.eq(verificationJobId))
                .forUpdate()
                .fetchOne()
                ?: abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        if (
            job.versionId != resultVersionId ||
            job.ocrResultId != ocrResultId ||
            job.status != SUCCEEDED_JOB_STATUS ||
            job.resultDigest != resultDigest
        ) {
            abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        }
        val ocr =
            selectFrom(BUSINESS_REGISTRATION_OCR_RESULTS)
                .where(BUSINESS_REGISTRATION_OCR_RESULTS.ID.eq(ocrResultId))
                .forUpdate()
                .fetchOne()
                ?: abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        if (ocr.versionId != resultVersionId) abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)

        val businessNumber = verifiedBusinessNumber(ocr.businessNumberNormalized)
        val representativeName = ocr.representativeNameNormalized?.trim().orEmpty()
        val openingDate = verifiedOpeningDate(ocr.openingDateNormalized)
        val companyName = ocr.companyNameNormalized?.trim().orEmpty()
        val businessAddress = ocr.businessAddressNormalized?.trim().orEmpty()
        if (representativeName.isEmpty() || representativeName.length > 100) {
            abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        }
        if (
            companyName.isEmpty() ||
            companyName.length > 200 ||
            businessAddress.isEmpty() ||
            businessAddress.length > 500 ||
            ocr.companyNameProvenance != CERTIFICATE_OCR_PROVENANCE ||
            ocr.businessAddressProvenance != CERTIFICATE_OCR_PROVENANCE
        ) {
            abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        }
        val confirmedProfile =
            try {
                CompanyRegistrationConfirmedProfile(
                    companyName = companyName,
                    baseAddress = businessAddress,
                    detailAddress = null,
                    telephoneNumber = command.telephoneNumber,
                )
            } catch (_: IllegalArgumentException) {
                abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
            }
        return CurrentProposal(
            identity = OfficialIdentity(businessNumber, representativeName, openingDate),
            confirmedProfile = confirmedProfile,
        )
    }

    /** 잠근 OCR 주소를 같은 transaction snapshot의 현재 지역 마스터에 대조해 저장 region을 정한다. */
    private fun DSLContext.resolveRegion(
        baseAddress: String?,
        referenceDate: LocalDate,
    ): Long? {
        val normalizedAddress = addressRegionSelectionPolicy.normalizeAddress(baseAddress) ?: return null
        val candidates = regionCandidateReader.find(this, normalizedAddress, referenceDate)
        return addressRegionSelectionPolicy.select(candidates)
    }

    private fun DSLContext.findUploaderActiveBusinessNumber(accountId: Long): String? =
        select(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)
            .from(ACCOUNT_BUSINESS_CONNECTIONS)
            .where(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(accountId))
            .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
            .fetchOne(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER)
            ?.trim()

    private fun DSLContext.lockUnverifiedIdentity(
        businessNumber: BusinessNumber,
        registeredAt: OffsetDateTime,
    ): LockedBusinessIdentity {
        val inserted =
            insertInto(BUSINESS_IDENTITIES)
                .set(BUSINESS_IDENTITIES.BUSINESS_NUMBER, businessNumber.value)
                .set(BUSINESS_IDENTITIES.STATUS, BusinessIdentityStatus.UNVERIFIED.name)
                .set(BUSINESS_IDENTITIES.CREATED_AT, registeredAt)
                .set(BUSINESS_IDENTITIES.UPDATED_AT, registeredAt)
                .onConflict(BUSINESS_IDENTITIES.BUSINESS_NUMBER)
                .doNothing()
                .execute()
        if (inserted !in 0..1) persistenceError("사업자 identity 생성 결과가 올바르지 않습니다.")
        val identity =
            select(
                BUSINESS_IDENTITIES.STATUS,
                BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID,
                BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID,
            ).from(BUSINESS_IDENTITIES)
                .where(BUSINESS_IDENTITIES.BUSINESS_NUMBER.eq(businessNumber.value))
                .forUpdate()
                .fetchOne()
                ?: persistenceError("사업자 identity를 잠글 수 없습니다.")
        val identityStatus = identity[BUSINESS_IDENTITIES.STATUS]
        if (identityStatus == BusinessIdentityStatus.VERIFIED.name) {
            abort(CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified)
        }
        if (identityStatus != BusinessIdentityStatus.UNVERIFIED.name) {
            persistenceError("지원하지 않는 사업자 identity 상태입니다.")
        }
        if (identity[BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID] != null) {
            persistenceError("미인증 사업자 identity에 인증 회사가 연결되어 있습니다.")
        }
        return LockedBusinessIdentity(identity[BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID])
    }

    /**
     * 신규 회사가 보유 업종 목록을 보내면 사용자가 고른 주력을 우선하고, 생략하면 유효한 나라장터 주력을 유지한다.
     * 수기 시공능력평가 업종도 같은 쿼리에서 함께 잠근다. 등록 transaction이 수기 값 저장까지 이어지므로,
     * 나중에 따로 잠그면 주력·수기 업종이 엇갈린 두 등록이 서로를 기다리는 교착이 생긴다.
     */
    private fun DSLContext.lockAndResolvePrimaryIndustry(
        result: BusinessRegistrationVerificationResultsRecord,
        command: RegisterVerifiedCompanyPersistenceCommand,
    ): ResolvedPrimaryIndustry {
        command.industries?.let { industries ->
            if (industries.primaryCode != command.requestedPrimaryIndustryCode.value) {
                abort(CompanyRegistrationPersistenceOutcome.PrimaryIndustryMismatch)
            }
            val selected =
                lockRegistrationIndustries(industries, command.manualCapabilityIndustryId)
                    ?: abort(CompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive)
            return ResolvedPrimaryIndustry(selected.primaryId, CompanyRegistrationPrimaryIndustrySource.USER_SELECTED, selected.ids)
        }
        var condition: Condition = INDUSTRIES.CODE.eq(command.requestedPrimaryIndustryCode.value)
        result.primaryIndustryId?.let { condition = condition.or(INDUSTRIES.ID.eq(it)) }
        command.manualCapabilityIndustryId?.let { condition = condition.or(INDUSTRIES.ID.eq(it)) }
        val locked =
            selectFrom(INDUSTRIES)
                .where(condition)
                .orderBy(INDUSTRIES.ID)
                .forUpdate()
                .fetch()
        val requested =
            locked.singleOrNull { it.code == command.requestedPrimaryIndustryCode.value }
                ?: abort(CompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive)
        if (requested.isActive != true || requested.deletedAt != null) {
            abort(CompanyRegistrationPersistenceOutcome.PrimaryIndustryNotActive)
        }
        val proposed = result.primaryIndustryId?.let { proposedId -> locked.singleOrNull { it.id == proposedId } }
        val validProposedCode =
            proposed
                ?.takeIf { it.isActive == true && it.deletedAt == null && it.code == result.primaryNaraIndustryCode }
                ?.code
        val requirement = CompanyRegistrationPrimaryIndustryRequirement.fromProposedIndustryCode(validProposedCode)
        val selection =
            try {
                requirement.select(command.requestedPrimaryIndustryCode)
            } catch (_: IllegalArgumentException) {
                abort(CompanyRegistrationPersistenceOutcome.PrimaryIndustryMismatch)
            }
        return ResolvedPrimaryIndustry(
            industryId = required(requested.id, "선택한 업종 ID가 없습니다."),
            source = selection.source,
        )
    }

    private fun DSLContext.lockAffectedConnections(
        uploaderAccountId: Long,
        businessNumber: BusinessNumber,
    ): List<AccountBusinessConnectionsRecord> =
        selectFrom(ACCOUNT_BUSINESS_CONNECTIONS)
            .where(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
            .and(
                ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID
                    .eq(uploaderAccountId)
                    .or(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER.eq(businessNumber.value)),
            ).orderBy(ACCOUNT_BUSINESS_CONNECTIONS.ID)
            .forUpdate()
            .fetch()

    private fun classifyConnections(
        locked: List<AccountBusinessConnectionsRecord>,
        uploaderAccountId: Long,
        businessNumber: BusinessNumber,
    ): TerminalConnections {
        val uploaderConnections = locked.filter { it.accountId == uploaderAccountId }
        if (uploaderConnections.size > 1) persistenceError("등록 Account의 ACTIVE connection이 둘 이상입니다.")
        val uploader = uploaderConnections.singleOrNull()
        if (uploader != null && uploader.businessNumber?.trim() != businessNumber.value) {
            abort(CompanyRegistrationPersistenceOutcome.ActiveConnectionBusinessNumberConflict)
        }
        val claimedConnectionId = uploader?.id?.let { required(it, "claim할 connection ID가 없습니다.") }
        val clearedConnectionIds =
            locked
                .filter { it.accountId != uploaderAccountId && it.businessNumber?.trim() == businessNumber.value }
                .map { required(it.id, "clear할 connection ID가 없습니다.") }
                .sorted()
        return TerminalConnections(claimedConnectionId, clearedConnectionIds)
    }

    /** rollout 이전 legacy job을 잠그고 non-terminal row만 방어적 취소 대상으로 반환한다. */
    private fun DSLContext.lockLegacyEnrichmentJobs(connectionIds: List<UUID>): Set<UUID> {
        if (connectionIds.isEmpty()) return emptySet()
        val jobs =
            selectFrom(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.CONNECTION_ID.`in`(connectionIds))
                .orderBy(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID)
                .forUpdate()
                .fetch()
        if (jobs.mapNotNull { it.id }.toSet().size != jobs.size) persistenceError("legacy 보강 job ID가 중복되었습니다.")
        return jobs
            .filter {
                it.status in
                    setOf(
                        AccountBusinessConnectionEnrichmentStatus.PENDING.name,
                        AccountBusinessConnectionEnrichmentStatus.PROCESSING.name,
                        AccountBusinessConnectionEnrichmentStatus.RETRY_WAIT.name,
                    )
            }.map { required(it.id, "잠근 legacy 보강 job ID가 없습니다.") }
            .toSet()
    }

    /** 희망 공고 금액대를 공식 identity와 같은 company insert에 포함해 등록 transaction에 묶는다. */
    private fun DSLContext.insertVerifiedCompany(
        command: RegisterVerifiedCompanyPersistenceCommand,
        identity: OfficialIdentity,
        confirmedProfile: CompanyRegistrationConfirmedProfile,
        regionId: Long?,
        registeredAt: OffsetDateTime,
    ): Long =
        insertInto(COMPANIES)
            .set(COMPANIES.TYPE, CompanyType.CLIENT.name)
            .set(COMPANIES.COMPANY_NAME, confirmedProfile.companyName)
            .set(COMPANIES.BUSINESS_NUMBER, identity.businessNumber.value)
            .set(COMPANIES.REPRESENTATIVE_NAME, identity.representativeName)
            .set(COMPANIES.BASE_ADDRESS, confirmedProfile.baseAddress)
            .set(COMPANIES.DETAIL_ADDRESS, confirmedProfile.detailAddress)
            .set(COMPANIES.REGION_ID, regionId)
            .set(COMPANIES.PHONE, confirmedProfile.telephoneNumber)
            .set(COMPANIES.PREFERRED_BID_NOTICE_AMOUNT_RANGE, command.preferredBidNoticeAmountRange?.name)
            .set(COMPANIES.OPENING_DATE, identity.openingDate)
            .set(COMPANIES.VERIFICATION_STATUS, VERIFIED_COMPANY_STATUS)
            .set(COMPANIES.VERIFIED_AT, registeredAt)
            .set(COMPANIES.VERIFIED_BY_DOCUMENT_VERSION_ID, command.versionId)
            .set(COMPANIES.CREATED_AT, registeredAt)
            .set(COMPANIES.UPDATED_AT, registeredAt)
            .returning(COMPANIES.ID)
            .fetchOne(COMPANIES.ID)
            ?: persistenceError("생성한 회사 ID를 반환받지 못했습니다.")

    private fun DSLContext.loadRegistrationPosition(membershipId: Long): RegistrationPosition {
        val record =
            select(COMPANY_POSITIONS.ID, COMPANY_POSITIONS.NAME, COMPANY_POSITIONS.TYPE)
                .from(COMPANY_MEMBERSHIPS)
                .join(COMPANY_POSITIONS)
                .on(COMPANY_POSITIONS.ID.eq(COMPANY_MEMBERSHIPS.POSITION_ID))
                .and(COMPANY_POSITIONS.COMPANY_ID.eq(COMPANY_MEMBERSHIPS.COMPANY_ID))
                .where(COMPANY_MEMBERSHIPS.ID.eq(membershipId))
                .fetchOne() ?: persistenceError("등록 replay의 직급을 찾을 수 없습니다.")
        return RegistrationPosition(
            required(record[COMPANY_POSITIONS.ID], "등록 직급 ID가 없습니다."),
            required(record[COMPANY_POSITIONS.NAME], "등록 직급 이름이 없습니다."),
            record[COMPANY_POSITIONS.TYPE] == CompanyPositionType.REPRESENTATIVE.name,
        )
    }

    private fun DSLContext.attachDocument(
        command: RegisterVerifiedCompanyPersistenceCommand,
        companyId: Long,
        registeredAt: OffsetDateTime,
    ) {
        val updated =
            update(COMPANY_DOCUMENTS)
                .set(COMPANY_DOCUMENTS.COMPANY_ID, companyId)
                .set(COMPANY_DOCUMENTS.UPDATED_AT, registeredAt)
                .where(COMPANY_DOCUMENTS.ID.eq(command.documentId))
                .and(COMPANY_DOCUMENTS.OWNER_ACCOUNT_ID.eq(command.accountId))
                .and(COMPANY_DOCUMENTS.CURRENT_VERSION_ID.eq(command.versionId))
                .and(COMPANY_DOCUMENTS.COMPANY_ID.isNull)
                .and(COMPANY_DOCUMENTS.STATUS.eq(ACTIVE_DOCUMENT_STATUS))
                .and(COMPANY_DOCUMENTS.DELETED_AT.isNull)
                .execute()
        if (updated != 1) abort(CompanyRegistrationPersistenceOutcome.StateConflict)
    }

    private fun DSLContext.verifyDocumentVersion(
        command: RegisterVerifiedCompanyPersistenceCommand,
        registeredAt: OffsetDateTime,
    ) {
        val updated =
            update(COMPANY_DOCUMENT_VERSIONS)
                .set(COMPANY_DOCUMENT_VERSIONS.STATUS, CompanyDocumentVersionStatus.VERIFIED.name)
                .set(COMPANY_DOCUMENT_VERSIONS.UPDATED_AT, registeredAt)
                .where(COMPANY_DOCUMENT_VERSIONS.ID.eq(command.versionId))
                .and(COMPANY_DOCUMENT_VERSIONS.DOCUMENT_ID.eq(command.documentId))
                .and(
                    COMPANY_DOCUMENT_VERSIONS.STATUS.eq(
                        CompanyDocumentVersionStatus.COMPANY_CONFIRMATION_REQUIRED.name,
                    ),
                ).execute()
        if (updated != 1) abort(CompanyRegistrationPersistenceOutcome.StateConflict)
    }

    private fun DSLContext.verifyIdentity(
        businessNumber: BusinessNumber,
        companyId: Long,
        versionId: UUID,
        mode: CompanyRegistrationMode,
        protectedUnverifiedCompanyId: Long?,
        registeredAt: OffsetDateTime,
    ) {
        var condition =
            BUSINESS_IDENTITIES.BUSINESS_NUMBER
                .eq(businessNumber.value)
                .and(BUSINESS_IDENTITIES.STATUS.eq(BusinessIdentityStatus.UNVERIFIED.name))
                .and(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID.isNull)
        condition =
            if (mode == CompanyRegistrationMode.CONVERTED) {
                condition.and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(companyId))
            } else if (protectedUnverifiedCompanyId != null) {
                condition.and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.eq(protectedUnverifiedCompanyId))
            } else {
                condition.and(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID.isNull)
            }
        val update =
            update(BUSINESS_IDENTITIES)
                .set(BUSINESS_IDENTITIES.STATUS, BusinessIdentityStatus.VERIFIED.name)
                .set(BUSINESS_IDENTITIES.VERIFIED_COMPANY_ID, companyId)
                .set(BUSINESS_IDENTITIES.VERIFIED_DOCUMENT_VERSION_ID, versionId)
                .set(BUSINESS_IDENTITIES.VERIFIED_AT, registeredAt)
                .set(BUSINESS_IDENTITIES.UPDATED_AT, registeredAt)
        val updated =
            if (protectedUnverifiedCompanyId == null) {
                update.setNull(BUSINESS_IDENTITIES.UNVERIFIED_COMPANY_ID)
            } else {
                update
            }.where(condition)
                .execute()
        if (updated != 1) abort(CompanyRegistrationPersistenceOutcome.StateConflict)
    }

    /** context 삭제, job 취소, connection terminal 전이를 모두 같은 DB 시각으로 처리한다. */
    private fun DSLContext.terminateConnections(
        terminal: TerminalConnections,
        lockedJobIds: Set<UUID>,
        uploaderAccountId: Long,
        businessNumber: BusinessNumber,
        registeredAt: OffsetDateTime,
    ) {
        val connectionIds = terminal.allConnectionIds
        if (connectionIds.isEmpty()) {
            if (lockedJobIds.isNotEmpty()) persistenceError("connection 없이 잠긴 보강 job이 있습니다.")
            return
        }
        val deletedContexts =
            deleteFrom(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS)
                .where(ACCOUNT_BUSINESS_CONNECTION_FILTER_CONTEXTS.CONNECTION_ID.`in`(connectionIds))
                .execute()
        if (deletedContexts !in 0..connectionIds.size) {
            persistenceError("connection 파생 filter 삭제 건수가 올바르지 않습니다.")
        }
        val cancelledJobs =
            if (lockedJobIds.isEmpty()) {
                0
            } else {
                update(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.STATUS, AccountBusinessConnectionEnrichmentStatus.CANCELLED.name)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.NEXT_ATTEMPT_AT, null as OffsetDateTime?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_OWNER, null as UUID?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LEASE_UNTIL, null as OffsetDateTime?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.LAST_FAILURE_CATEGORY, null as String?)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.COMPLETED_AT, registeredAt)
                    .set(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.UPDATED_AT, registeredAt)
                    .where(ACCOUNT_BUSINESS_CONNECTION_ENRICHMENT_JOBS.ID.`in`(lockedJobIds))
                    .execute()
            }
        if (cancelledJobs != lockedJobIds.size) persistenceError("legacy 보강 job 취소 상태가 충돌했습니다.")

        terminal.claimedConnectionId?.let { connectionId ->
            val claimed =
                update(ACCOUNT_BUSINESS_CONNECTIONS)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.STATUS, AccountBusinessConnectionStatus.CLAIMED.name)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.CLAIMED_AT, registeredAt)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.CLEARED_AT, null as OffsetDateTime?)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.CLEAR_REASON, null as String?)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.UPDATED_AT, registeredAt)
                    .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.eq(connectionId))
                    .and(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.eq(uploaderAccountId))
                    .and(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER.eq(businessNumber.value))
                    .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
                    .execute()
            if (claimed != 1) abort(CompanyRegistrationPersistenceOutcome.StateConflict)
        }
        if (terminal.clearedConnectionIds.isNotEmpty()) {
            val cleared =
                update(ACCOUNT_BUSINESS_CONNECTIONS)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.STATUS, AccountBusinessConnectionStatus.CLEARED.name)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.CLAIMED_AT, null as OffsetDateTime?)
                    .set(ACCOUNT_BUSINESS_CONNECTIONS.CLEARED_AT, registeredAt)
                    .set(
                        ACCOUNT_BUSINESS_CONNECTIONS.CLEAR_REASON,
                        AccountBusinessConnectionClearReason.COMPANY_VERIFIED_BY_OTHER_ACCOUNT.name,
                    ).set(ACCOUNT_BUSINESS_CONNECTIONS.UPDATED_AT, registeredAt)
                    .where(ACCOUNT_BUSINESS_CONNECTIONS.ID.`in`(terminal.clearedConnectionIds))
                    .and(ACCOUNT_BUSINESS_CONNECTIONS.ACCOUNT_ID.ne(uploaderAccountId))
                    .and(ACCOUNT_BUSINESS_CONNECTIONS.BUSINESS_NUMBER.eq(businessNumber.value))
                    .and(ACCOUNT_BUSINESS_CONNECTIONS.STATUS.eq(AccountBusinessConnectionStatus.ACTIVE.name))
                    .execute()
            if (cleared != terminal.clearedConnectionIds.size) {
                abort(CompanyRegistrationPersistenceOutcome.StateConflict)
            }
        }
    }

    private fun DSLContext.insertRegistrationRequest(
        command: RegisterVerifiedCompanyPersistenceCommand,
        businessNumber: BusinessNumber,
        selectedIndustry: ResolvedPrimaryIndustry,
        companyId: Long,
        membershipId: Long,
        registrationMode: CompanyRegistrationMode,
        conflictCaseId: Long?,
        registeredAt: OffsetDateTime,
    ) {
        val inserted =
            insertInto(COMPANY_REGISTRATION_REQUESTS)
                .set(COMPANY_REGISTRATION_REQUESTS.ACCOUNT_ID, command.accountId)
                .set(COMPANY_REGISTRATION_REQUESTS.IDEMPOTENCY_KEY, command.idempotencyKey)
                .set(COMPANY_REGISTRATION_REQUESTS.REQUEST_DIGEST, command.requestDigest.value)
                .set(COMPANY_REGISTRATION_REQUESTS.PROPOSAL_ID, command.proposalId.value)
                .set(COMPANY_REGISTRATION_REQUESTS.PROPOSAL_REVISION, command.proposalRevision.value)
                .set(COMPANY_REGISTRATION_REQUESTS.DOCUMENT_ID, command.documentId)
                .set(COMPANY_REGISTRATION_REQUESTS.VERSION_ID, command.versionId)
                .set(COMPANY_REGISTRATION_REQUESTS.BUSINESS_NUMBER, businessNumber.value)
                .set(COMPANY_REGISTRATION_REQUESTS.SELECTED_PRIMARY_INDUSTRY_ID, selectedIndustry.industryId)
                .set(COMPANY_REGISTRATION_REQUESTS.PRIMARY_INDUSTRY_SOURCE, selectedIndustry.source.name)
                .set(COMPANY_REGISTRATION_REQUESTS.COMPANY_ID, companyId)
                .set(COMPANY_REGISTRATION_REQUESTS.MEMBERSHIP_ID, membershipId)
                .set(COMPANY_REGISTRATION_REQUESTS.REGISTRATION_MODE, registrationMode.name)
                .set(COMPANY_REGISTRATION_REQUESTS.CONFLICT_CHOICE, command.conflictChoice?.name)
                .set(COMPANY_REGISTRATION_REQUESTS.CONFLICT_CASE_ID, conflictCaseId)
                .set(COMPANY_REGISTRATION_REQUESTS.CREATED_AT, registeredAt)
                .set(COMPANY_REGISTRATION_REQUESTS.COMPLETED_AT, registeredAt)
                .execute()
        if (inserted != 1) persistenceError("회사 등록 요청 결과를 정확히 한 건 저장해야 합니다.")
    }

    private fun DSLContext.databaseNow(): OffsetDateTime =
        required(
            select(DSL.currentOffsetDateTime()).fetchOne(0, OffsetDateTime::class.java),
            "DB 현재시각을 조회할 수 없습니다.",
        )

    private fun verifiedBusinessNumber(value: String?): BusinessNumber =
        try {
            BusinessNumber.of(value?.trim())
        } catch (_: MateException) {
            abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        }

    private fun verifiedOpeningDate(value: String?): LocalDate {
        val normalized = value?.trim() ?: abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        return try {
            LocalDate.parse(normalized, DateTimeFormatter.BASIC_ISO_DATE)
        } catch (_: DateTimeParseException) {
            abort(CompanyRegistrationPersistenceOutcome.ProposalNotReady)
        }
    }

    private fun mapConstraintViolation(exception: DataAccessException): CompanyRegistrationPersistenceOutcome {
        val constraintName = exception.postgresConstraintName()
        return when (constraintName) {
            COMPANY_VERIFIED_BUSINESS_NUMBER_UNIQUE -> CompanyRegistrationPersistenceOutcome.BusinessAlreadyVerified
            COMPANY_VERIFIED_VERSION_UNIQUE,
            IDENTITY_VERIFIED_VERSION_UNIQUE,
            REGISTRATION_PROPOSAL_UNIQUE,
            -> CompanyRegistrationPersistenceOutcome.ProposalNotReady
            ACTIVE_MEMBERSHIP_UNIQUE -> CompanyRegistrationPersistenceOutcome.AccountAlreadyHasCompany
            REGISTRATION_REQUEST_PRIMARY_KEY -> CompanyRegistrationPersistenceOutcome.IdempotencyConflict
            null -> persistenceError("회사 등록 transaction을 완료할 수 없습니다.")
            else -> persistenceError("회사 등록 DB 제약을 만족할 수 없습니다.")
        }
    }

    private fun Throwable.postgresConstraintName(): String? {
        var current: Throwable? = this
        while (current != null) {
            if (current is PSQLException) return current.serverErrorMessage?.constraint
            current = current.cause
        }
        return null
    }

    private fun abort(outcome: CompanyRegistrationPersistenceOutcome): Nothing = throw RegistrationOutcomeException(outcome)

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** PostgreSQL SQL·detail이 로그 cause chain으로 전파되지 않도록 안전한 내부 오류만 만든다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private class RegistrationOutcomeException(
        val outcome: CompanyRegistrationPersistenceOutcome,
    ) : RuntimeException(null, null, false, false)

    private data class LockedProposal(
        val result: BusinessRegistrationVerificationResultsRecord,
        val versionId: UUID,
        val versionDocumentId: UUID,
        val versionStatus: String,
        val documentId: UUID,
        val documentCompanyId: Long?,
        val currentVersionId: UUID,
    ) {
        override fun toString(): String = "LockedProposal(versionId=$versionId, documentId=$documentId, values=[REDACTED])"
    }

    private data class CurrentProposal(
        val identity: OfficialIdentity,
        val confirmedProfile: CompanyRegistrationConfirmedProfile,
    )

    private data class CurrentRegistrationCompany(
        val companyId: Long,
        val businessNumber: BusinessNumber,
        val verificationStatus: String,
        val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    )

    private data class CorrectionRegistrationPreflight(
        val companyId: Long,
        val oldBusinessNumber: BusinessNumber,
        val preferredBidNoticeAmountRange: PreferredBidNoticeAmountRange?,
    )

    private data class LockedBusinessIdentity(
        val unverifiedCompanyId: Long?,
    )

    private data class OfficialIdentity(
        val businessNumber: BusinessNumber,
        val representativeName: String,
        val openingDate: LocalDate,
    ) {
        override fun toString(): String = "OfficialIdentity(values=[REDACTED])"
    }

    private data class ResolvedPrimaryIndustry(
        val industryId: Long,
        val source: CompanyRegistrationPrimaryIndustrySource,
        val selectedIds: Set<Long>? = null,
    )

    private data class RegistrationPosition(
        val id: Long,
        val name: String,
        val representative: Boolean,
    )

    private data class RegistrationWriteResult(
        val companyId: Long,
        val membershipId: Long,
        val positionId: Long,
        val positionName: String,
        val representative: Boolean,
        val permissions: CompanyPermissionSet,
        val mode: CompanyRegistrationMode,
        val conflict: CompanyMergeCaseSummary?,
    )

    /** 순수 충돌 결정에 필요한 DB 잠금·권한 확인을 마친 등록 실행 계획이다. */
    private sealed interface RegistrationPlan {
        data class CreateVerified(
            val sourceCompanyId: Long?,
            val proposeMerge: Boolean,
        ) : RegistrationPlan

        data class ReuseAsMember(
            val company: ExistingUnverifiedCompany,
        ) : RegistrationPlan
    }

    private data class TerminalConnections(
        val claimedConnectionId: UUID?,
        val clearedConnectionIds: List<UUID>,
    ) {
        val allConnectionIds: List<UUID> = (listOfNotNull(claimedConnectionId) + clearedConnectionIds).sorted()
    }

    private companion object {
        const val ACTIVE_DOCUMENT_STATUS = "ACTIVE"
        const val ACCEPTED_OUTCOME = "ACCEPTED"
        const val MATCHED_AUTHENTICITY = "MATCHED"
        const val ACTIVE_BUSINESS_STATUS = "ACTIVE"
        const val SUCCEEDED_JOB_STATUS = "SUCCEEDED"
        const val VERIFIED_COMPANY_STATUS = "VERIFIED"
        const val CERTIFICATE_OCR_PROVENANCE = "BUSINESS_REGISTRATION_CERTIFICATE_OCR"
        val CURRENT_NARA_STATUSES = setOf("REGISTERED", "NOT_REGISTERED")

        const val COMPANY_VERIFIED_BUSINESS_NUMBER_UNIQUE = "uq_companies_active_verified_business_number"
        const val COMPANY_VERIFIED_VERSION_UNIQUE = "uq_companies_verified_document_version"
        const val IDENTITY_VERIFIED_VERSION_UNIQUE = "business_identities_verified_document_version_id_key"
        const val ACTIVE_MEMBERSHIP_UNIQUE = "uq_company_memberships_active_account"
        const val REGISTRATION_REQUEST_PRIMARY_KEY = "pk_company_registration_requests"
        const val REGISTRATION_PROPOSAL_UNIQUE = "uq_company_registration_requests_proposal"
    }
}
