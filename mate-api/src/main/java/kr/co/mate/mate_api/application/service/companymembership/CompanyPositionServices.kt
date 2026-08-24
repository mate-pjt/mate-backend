package kr.co.mate.mate_api.application.service.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.CreateCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.DeleteCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.DeletedCompanyPositionResult
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPositionsQuery
import kr.co.mate.mate_api.application.port.input.companymembership.GetCompanyPositionsUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.RenameCompanyPositionCommand
import kr.co.mate.mate_api.application.port.input.companymembership.RenameCompanyPositionUseCase
import kr.co.mate.mate_api.application.port.out.companymembership.ActiveCompanyPositionNameConflictException
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipTransactionPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyPositionPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPositionName
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyPositionErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 활성 회사와 목록 조회 leaf만 확인하고 position read model을 반환한다. */
@Service
@Transactional(readOnly = true)
class CompanyPositionQueryService(
    private val positions: CompanyPositionPort,
    private val authorization: CompanyAuthorizationUseCase,
) : GetCompanyPositionsUseCase {
    override fun get(query: GetCompanyPositionsQuery): List<CompanyPositionResult> {
        if (!positions.existsActiveCompany(query.companyId)) companyNotFound()
        authorization.requirePermission(
            query.accountId,
            query.companyId,
            CompanyPermission.COMPANY_MEMBER_LIST_VIEW,
        )
        return positions.findAllActive(query.companyId).map { it.toResult() }
    }
}

/** 회사 lock 아래 current leaf를 다시 확인하고 custom position mutation만 조율한다. */
@Service
class CompanyPositionCommandService(
    private val memberships: CompanyMembershipTransactionPort,
    private val positions: CompanyPositionPort,
    private val authorization: CompanyAuthorizationUseCase,
    private val clock: Clock,
) : CreateCompanyPositionUseCase,
    RenameCompanyPositionUseCase,
    DeleteCompanyPositionUseCase {
    @Transactional
    override fun create(command: CreateCompanyPositionCommand): CompanyPositionResult {
        val name = CompanyPositionName.custom(command.name)
        lockAndAuthorize(command.accountId, command.companyId)
        return try {
            positions.insertCustom(command.companyId, name.value, OffsetDateTime.now(clock)).toResult()
        } catch (_: ActiveCompanyPositionNameConflictException) {
            positionNameConflict()
        }
    }

    @Transactional
    override fun rename(command: RenameCompanyPositionCommand): CompanyPositionResult {
        requirePositiveVersion(command.expectedVersion)
        val name = CompanyPositionName.custom(command.name)
        lockAndAuthorize(command.accountId, command.companyId)
        val current = requireMutableCurrent(command.companyId, command.positionId, command.expectedVersion)
        if (current.name == name.value) return current.toResult()

        val updatedAt = OffsetDateTime.now(clock)
        val updated =
            try {
                positions.renameCustom(
                    command.companyId,
                    command.positionId,
                    command.expectedVersion,
                    name.value,
                    updatedAt,
                )
            } catch (_: ActiveCompanyPositionNameConflictException) {
                positionNameConflict()
            }
        if (!updated) stalePosition()
        return current.copy(name = name.value, version = current.version + 1L, updatedAt = updatedAt).toResult()
    }

    @Transactional
    override fun delete(command: DeleteCompanyPositionCommand): DeletedCompanyPositionResult {
        requirePositiveVersion(command.expectedVersion)
        lockAndAuthorize(command.accountId, command.companyId)
        val current = requireMutableCurrent(command.companyId, command.positionId, command.expectedVersion)
        if (positions.countActiveMembershipReferences(command.companyId, command.positionId) > 0) {
            throw MateException(CompanyPositionErrorCode.POSITION_IN_USE)
        }
        val deletedAt = OffsetDateTime.now(clock)
        if (!positions.softDeleteCustom(command.companyId, command.positionId, current.version, deletedAt)) stalePosition()
        return DeletedCompanyPositionResult(current.id, current.version + 1L, deletedAt)
    }

    private fun lockAndAuthorize(
        accountId: Long,
        companyId: Long,
    ) {
        if (!memberships.lockCompany(companyId)) companyNotFound()
        authorization.requirePermission(accountId, companyId, CompanyPermission.COMPANY_POSITION_MANAGE)
    }

    private fun requireMutableCurrent(
        companyId: Long,
        positionId: Long,
        expectedVersion: Long,
    ): CompanyPositionRecord {
        val current = positions.findActiveById(companyId, positionId) ?: positionNotFound()
        if (current.type == CompanyPositionType.REPRESENTATIVE) {
            throw MateException(CompanyPositionErrorCode.SYSTEM_POSITION_IMMUTABLE)
        }
        if (current.version != expectedVersion) stalePosition()
        return current
    }

    private fun requirePositiveVersion(version: Long) {
        if (version <= 0L) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "expectedVersion은 양수여야 합니다.")
    }
}

private fun CompanyPositionRecord.toResult(): CompanyPositionResult = CompanyPositionResult(id, name, type, version, createdAt, updatedAt)

private fun companyNotFound(): Nothing = throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)

private fun positionNotFound(): Nothing = throw MateException(CompanyPositionErrorCode.POSITION_NOT_FOUND)

private fun positionNameConflict(): Nothing = throw MateException(CompanyPositionErrorCode.ACTIVE_POSITION_NAME_CONFLICT)

private fun stalePosition(): Nothing = throw MateException(CompanyPositionErrorCode.STALE_POSITION_VERSION)
