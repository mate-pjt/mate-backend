package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyUnlistedRepresentative
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** capability current/history와 authoritative report의 unresolved count를 읽는 persistence 경계다. */
interface CompanyConstructionCapabilityReadPort {
    /** current 또는 cutoff 시점의 entry를 최대 limit까지 읽는다. */
    fun findEntries(query: CompanyConstructionCapabilityReadQuery): List<CompanyConstructionCapabilityReadModel>

    /** raw 식별자를 노출하지 않고 선택 시점의 authoritative report unresolved count를 반환한다. */
    fun countUnmappedObservations(query: CompanyConstructionCapabilityReadQuery): Int

    /** 선택 시점의 authoritative report에서 금액이나 업종이 없어 entry가 되지 못한 대표면허 행을 반환한다. */
    fun findUnlistedRepresentatives(query: CompanyConstructionCapabilityReadQuery): List<CompanyUnlistedRepresentative>
}

/** capability SQL에 필요한 회사·날짜·bounded read 조건이다. */
data class CompanyConstructionCapabilityReadQuery(
    val companyId: Long,
    val asOf: LocalDate?,
    val cutoff: OffsetDateTime?,
    val limit: Int,
)

/** persistence 밖으로 jOOQ 타입을 노출하지 않는 capability 조회 행이다. */
data class CompanyConstructionCapabilityReadModel(
    val assessmentId: UUID,
    val version: Long,
    val industryId: Long,
    val industryCode: String,
    val industryName: String,
    val assessmentSubjectName: String,
    val amountKrw: BigDecimal,
    val assessmentYear: Int?,
    val representativeLicense: Boolean?,
    val snapshotDate: LocalDate?,
    val provenanceType: CompanyProfileValueSource,
) {
    init {
        require(version > 0L) { "Capability version must be positive" }
    }

    override fun toString(): String =
        "CompanyConstructionCapabilityReadModel(assessmentId=$assessmentId, version=$version, industryId=$industryId, value=[REDACTED])"
}
