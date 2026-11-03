package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/** 마지막으로 관측한 계약방법 상세. 출처가 없는 기존 grade/raw도 버리지 않고 보존한다. */
data class ContractMethodDetailSnapshot(
    val sourceVersionAt: OffsetDateTime? = null,
    val sourcePayloadId: Long? = null,
    val contractMethod: ContractMethod? = null,
    val grade: Int? = null,
    val raw: String? = null,
) {
    /**
     * 상세 관측과 현재 공고의 버전·방법을 비교한다. 미확인을 무등급으로 취급하지 않는다.
     * @param currentVersion 현재 공고가 실제로 저장한 원문 버전. null이면 상세의 현재성을 확인할 수 없다.
     * @param currentMethod 현재 공고의 기본 계약방법
     * @return 일치하면 CURRENT, 더 최신 본문이면 STALE, 출처 미확인 또는 모순이면 UNAVAILABLE
     */
    fun statusFor(
        currentVersion: OffsetDateTime?,
        currentMethod: ContractMethod?,
    ): ContractMethodDetailStatus {
        if (sourceVersionAt == null || sourcePayloadId == null || contractMethod == null || raw == null || currentVersion == null) {
            return ContractMethodDetailStatus.UNAVAILABLE
        }
        val detailInstant = sourceVersionAt.toDatabaseInstant()
        val currentInstant = currentVersion.toDatabaseInstant()
        return when {
            detailInstant < currentInstant -> ContractMethodDetailStatus.STALE
            detailInstant == currentInstant && contractMethod == currentMethod -> ContractMethodDetailStatus.CURRENT
            else -> ContractMethodDetailStatus.UNAVAILABLE
        }
    }

    /** PostgreSQL timestamp(6)의 마이크로초 반올림과 동일한 instant로 비교해 offset 차이를 무시한다. */
    private fun OffsetDateTime.toDatabaseInstant() = toInstant().plusNanos(500).truncatedTo(ChronoUnit.MICROS)
}

/** CURRENT의 null 등급은 확인된 무등급이며 STALE/UNAVAILABLE의 상세 부재와 다르다. */
enum class ContractMethodDetailStatus { CURRENT, STALE, UNAVAILABLE }
