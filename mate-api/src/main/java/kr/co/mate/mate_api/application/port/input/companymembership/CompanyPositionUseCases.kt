package kr.co.mate.mate_api.application.port.input.companymembership

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import java.time.OffsetDateTime

fun interface GetCompanyPositionsUseCase {
    fun get(query: GetCompanyPositionsQuery): List<CompanyPositionResult>
}

fun interface CreateCompanyPositionUseCase {
    fun create(command: CreateCompanyPositionCommand): CompanyPositionResult
}

fun interface RenameCompanyPositionUseCase {
    fun rename(command: RenameCompanyPositionCommand): CompanyPositionResult
}

fun interface DeleteCompanyPositionUseCase {
    fun delete(command: DeleteCompanyPositionCommand): DeletedCompanyPositionResult
}

data class GetCompanyPositionsQuery(
    val accountId: Long,
    val companyId: Long,
)

data class CreateCompanyPositionCommand(
    val accountId: Long,
    val companyId: Long,
    val name: String,
)

data class RenameCompanyPositionCommand(
    val accountId: Long,
    val companyId: Long,
    val positionId: Long,
    val name: String,
    val expectedVersion: Long,
)

data class DeleteCompanyPositionCommand(
    val accountId: Long,
    val companyId: Long,
    val positionId: Long,
    val expectedVersion: Long,
)

data class CompanyPositionResult(
    val id: Long,
    val name: String,
    val type: CompanyPositionType,
    val version: Long,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

data class DeletedCompanyPositionResult(
    val positionId: Long,
    val version: Long,
    val deletedAt: OffsetDateTime,
)
