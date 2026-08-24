package kr.co.mate.mate_api.application.port.out.companymembership.result

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import java.time.OffsetDateTime

data class CompanyPositionRecord(
    val id: Long,
    val companyId: Long,
    val type: CompanyPositionType,
    val name: String,
    val version: Long,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val deletedAt: OffsetDateTime?,
)
