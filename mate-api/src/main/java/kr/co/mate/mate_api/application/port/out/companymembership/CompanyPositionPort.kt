package kr.co.mate.mate_api.application.port.out.companymembership

import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyPositionRecord
import java.time.OffsetDateTime

interface CompanyPositionPort {
    fun existsActiveCompany(companyId: Long): Boolean

    fun findAllActive(companyId: Long): List<CompanyPositionRecord>

    fun findActiveById(
        companyId: Long,
        positionId: Long,
    ): CompanyPositionRecord?

    fun findRepresentative(companyId: Long): CompanyPositionRecord?

    fun findActiveCustomByName(
        companyId: Long,
        name: String,
    ): CompanyPositionRecord?

    fun insertCustom(
        companyId: Long,
        name: String,
        createdAt: OffsetDateTime,
    ): CompanyPositionRecord

    fun renameCustom(
        companyId: Long,
        positionId: Long,
        expectedVersion: Long,
        name: String,
        updatedAt: OffsetDateTime,
    ): Boolean

    fun countActiveMembershipReferences(
        companyId: Long,
        positionId: Long,
    ): Int

    fun softDeleteCustom(
        companyId: Long,
        positionId: Long,
        expectedVersion: Long,
        deletedAt: OffsetDateTime,
    ): Boolean
}

/** 활성 직급 이름 unique constraint만 application conflict로 번역하기 위한 persistence 경계 예외다. */
class ActiveCompanyPositionNameConflictException(
    cause: Throwable,
) : RuntimeException(cause)
