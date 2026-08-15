package kr.co.mate.mate_api.domain.companyprofile.report

import java.math.BigInteger
import java.security.MessageDigest
import java.util.Locale

/** 회사 evidence와 분리된 capability·certification observation의 동일성 및 충돌 정책이다. */
object ProcurementCompanyReportObservationMergePolicy {
    /** capability canonical 값만 사용해 raw 표기와 회사 정보에 영향받지 않는 fingerprint를 만든다. */
    fun capabilityFingerprint(
        normalizedSourceName: String,
        amountKrw: BigInteger?,
        representativeLicense: Boolean?,
    ): String {
        val amountToken = amountKrw?.let { "VALUE:$it" } ?: "NULL"
        val representativeToken =
            when (representativeLicense) {
                true -> "YES"
                false -> "NO"
                null -> "UNKNOWN"
            }
        val canonicalValue =
            "${normalizedSourceName.length}:$normalizedSourceName\u001f$amountToken\u001f$representativeToken"
        return MessageDigest
            .getInstance("SHA-256")
            .digest(canonicalValue.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    /** 저장된 회사 인증과 현재 row 인증의 신규·동일·충돌 여부를 판정한다. */
    fun decideCertification(
        stored: Map<ProcurementCompanyCertificationType, ProcurementCompanyCertificationStatus>,
        expected: Map<ProcurementCompanyCertificationType, ProcurementCompanyCertificationStatus>,
    ): ProcurementCompanyCertificationMergeDecision =
        when {
            stored.isEmpty() -> ProcurementCompanyCertificationMergeDecision.NEW
            stored == expected -> ProcurementCompanyCertificationMergeDecision.SAME
            else -> ProcurementCompanyCertificationMergeDecision.CONFLICT
        }

    /** 저장된 capability fingerprint와 현재 canonical fingerprint를 비교한다. */
    fun decideCapability(
        existingFingerprint: String?,
        candidateFingerprint: String,
    ): ProcurementCompanyCapabilityMergeDecision =
        when {
            existingFingerprint == null -> ProcurementCompanyCapabilityMergeDecision.NEW
            existingFingerprint == candidateFingerprint -> ProcurementCompanyCapabilityMergeDecision.DUPLICATE
            else -> ProcurementCompanyCapabilityMergeDecision.CONFLICT
        }
}

/** 회사별 certification observation의 merge 판정이다. */
enum class ProcurementCompanyCertificationMergeDecision {
    NEW,
    SAME,
    CONFLICT,
}

/** 회사·정규화 source 업종별 capability observation의 merge 판정이다. */
enum class ProcurementCompanyCapabilityMergeDecision {
    NEW,
    DUPLICATE,
    CONFLICT,
}
