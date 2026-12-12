package kr.co.mate.mate_api.application.service.bid.personalfilter

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ImportCompanyPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ResetPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.SavePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSourceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterReferenceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterSnapshot
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.command.ReplacePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.result.PersonalBidNoticeFilterReplaceResult
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 개인 저장값을 우선해 공고 필터를 제공하고 회사 기본값 가져오기와 충돌 없는 저장을 조정한다. */
@Service
@Transactional(readOnly = true)
class PersonalBidNoticeFilterService(
    private val snapshots: PersonalBidNoticeFilterPersistencePort,
    private val references: PersonalBidNoticeFilterReferenceQueryPort,
    private val memberships: CompanyMembershipQueryPort,
    private val companyLocks: CompanyMutationLockPort,
    private val companySources: CurrentCompanyBidNoticeFilterSourceQueryPort,
    private val clock: Clock,
    private val accounts: AccountPort,
) : PersonalBidNoticeFilterUseCase {
    private val projector = CompanyBidNoticeFilterProjector()

    /** 개인 저장값, 회사 기본값, 빈 기본값 순서로 현재 화면에 적용할 필터를 결정한다. */
    override fun get(accountId: Long): PersonalBidNoticeFilterResult {
        requireAccountId(accountId)
        val saved = snapshots.find(accountId)
        val company = currentCompanySource(accountId)
        if (saved != null) return saved.toResult(company != null)
        if (company != null) return companyDefault(projector.project(company))
        return PersonalBidNoticeFilterResult(
            PersonalBidNoticeFilterSource.EMPTY_DEFAULT,
            null,
            false,
            PersonalBidNoticeFilter.empty(),
        )
    }

    /** 지역·업종 코드가 현재 유효한지 확인한 뒤 사용자가 수정한 필터를 저장한다. */
    @Transactional
    override fun save(command: SavePersonalBidNoticeFilterCommand): PersonalBidNoticeFilterResult {
        validateCommand(command.accountId, command.expectedVersion)
        validateReferences(command.filter)
        val saved = replace(command.accountId, command.expectedVersion, command.filter)
        return saved.toResult(currentCompanySource(command.accountId) != null)
    }

    /** 빈 필터도 명시적으로 저장해 회사 정보가 다시 자동 적용되지 않게 한다. */
    @Transactional
    override fun reset(command: ResetPersonalBidNoticeFilterCommand): PersonalBidNoticeFilterResult {
        validateCommand(command.accountId, command.expectedVersion)
        val saved = replace(command.accountId, command.expectedVersion, PersonalBidNoticeFilter.empty())
        return saved.toResult(currentCompanySource(command.accountId) != null)
    }

    /** 현재 소속을 재확인해 회사 조건을 복사한다. 복사할 조건이 없으면 개인 필터와 버전을 보존한다. */
    @Transactional
    override fun importCompany(command: ImportCompanyPersonalBidNoticeFilterCommand): PersonalBidNoticeFilterResult {
        validateCommand(command.accountId, command.expectedVersion)
        if (command.confirmedCompanyId != null && command.confirmedCompanyId <= 0L) {
            invalidInput("confirmedCompanyId는 양수여야 합니다.")
        }
        val hint = memberships.findActiveByAccountId(command.accountId) ?: companyNotFound()
        if (!companyLocks.lockCompany(hint.companyId)) companyNotFound()

        // 회사 잠금 뒤 현재 소속을 다시 확인해야 탈퇴나 회사 변경 직전 값을 복사하지 않는다.
        val current = memberships.findActiveByAccountId(command.accountId) ?: stateConflict()
        if (current.companyId != hint.companyId) stateConflict()
        // 사용자가 화면에서 확인한 회사가 실행 시점의 소속 회사와 다르면 다른 회사의 조건을 저장하지 않는다.
        if (command.confirmedCompanyId != null && command.confirmedCompanyId != current.companyId) stateConflict()
        val source = companySources.findActive(current.companyId) ?: companyNotFound()
        val companyFilter = projector.project(source)
        if (companyFilter == PersonalBidNoticeFilter.empty()) {
            val saved = snapshots.find(command.accountId)
            if (saved?.version != command.expectedVersion) stateConflict()
            return saved?.toResult(canImportCompany = true) ?: companyDefault(companyFilter)
        }
        return replace(command.accountId, command.expectedVersion, companyFilter).toResult(canImportCompany = true)
    }

    /** 사용자의 현재 소속과 삭제되지 않은 회사를 차례로 확인해 회사 기본값 재료를 찾는다. */
    private fun currentCompanySource(accountId: Long): CurrentCompanyBidNoticeFilterSource? {
        val membership = memberships.findActiveByAccountId(accountId) ?: return null
        return companySources.findActive(membership.companyId)
    }

    /** 요청한 지역·업종이 모두 현재 선택 가능한 코드인지 확인한다. */
    private fun validateReferences(filter: PersonalBidNoticeFilter) {
        if (references.findActiveRegionCodes(filter.regionCodes) != filter.regionCodes) {
            invalidInput("현재 사용할 수 없는 지역 코드가 포함되어 있습니다.")
        }
        if (references.findActiveIndustryCodes(filter.industryCodes) != filter.industryCodes) {
            invalidInput("현재 사용할 수 없는 업종 코드가 포함되어 있습니다.")
        }
    }

    /** 화면이 본 버전과 현재 저장 버전을 비교해 다른 변경을 덮어쓰지 않고 새 값을 저장한다. */
    private fun replace(
        accountId: Long,
        expectedVersion: Long?,
        filter: PersonalBidNoticeFilter,
    ): PersonalBidNoticeFilterSnapshot =
        when (
            val result =
                snapshots.replace(
                    ReplacePersonalBidNoticeFilterCommand(
                        accountId,
                        expectedVersion,
                        filter,
                        OffsetDateTime.now(clock),
                    ),
                )
        ) {
            is PersonalBidNoticeFilterReplaceResult.Saved -> result.snapshot
            PersonalBidNoticeFilterReplaceResult.Conflict -> stateConflict()
        }

    private fun validateCommand(
        accountId: Long,
        expectedVersion: Long?,
    ) {
        requireAccountId(accountId)
        if (expectedVersion != null && expectedVersion <= 0L) invalidInput("expectedVersion은 양수여야 합니다.")
        // 최초 저장과 초기화, 회사 조건 가져오기도 탈퇴와 같은 순서로 계정을 먼저 잠근다.
        val account = accounts.findByIdForUpdate(accountId)
        if (account?.status != AccountStatus.ACTIVE || account.deletedAt != null) {
            throw MateException(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
        }
    }

    private fun requireAccountId(accountId: Long) {
        if (accountId <= 0L) invalidInput("계정 ID는 양수여야 합니다.")
    }

    /** 개인 저장 이력이 없는 계정에는 버전 없이 현재 회사의 조건을 돌려준다. */
    private fun companyDefault(filter: PersonalBidNoticeFilter): PersonalBidNoticeFilterResult =
        PersonalBidNoticeFilterResult(PersonalBidNoticeFilterSource.COMPANY_DEFAULT, null, true, filter)

    private fun PersonalBidNoticeFilterSnapshot.toResult(canImportCompany: Boolean): PersonalBidNoticeFilterResult =
        PersonalBidNoticeFilterResult(PersonalBidNoticeFilterSource.SAVED, version, canImportCompany, filter)

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)

    private fun stateConflict(): Nothing = throw MateException(GlobalErrorCode.RESOURCE_CONFLICT)

    private fun companyNotFound(): Nothing = throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)
}
