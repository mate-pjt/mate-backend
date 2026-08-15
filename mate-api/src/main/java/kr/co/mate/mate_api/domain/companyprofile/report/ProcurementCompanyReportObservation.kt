package kr.co.mate.mate_api.domain.companyprofile.report

import java.math.BigInteger

/** 보고서가 제공하는 세 기업 인증 종류다. */
enum class ProcurementCompanyCertificationType {
    WOMEN_OWNED,
    DISABLED_OWNED,
    SOCIAL_ENTERPRISE,
}

/** Y/N/blank 원문을 손실 없이 구분하는 인증 관측 상태다. */
enum class ProcurementCompanyCertificationStatus {
    YES,
    NO,
    UNKNOWN,
}

/** 업종 resolver 결과를 capability observation에 고정해 두는 상태다. */
enum class ProcurementCompanyReportMappingStatus {
    CURRENT_CODE,
    CURRENT_NAME,
    OFFICIAL_ALIAS,
    OFFICIAL_SUCCESSOR,
    AMBIGUOUS,
    UNMAPPED,
}

/** snapshot company에 속하는 시공능력평가액 관측이다. */
data class ProcurementCompanyCapabilityObservation(
    val sourceRowNumber: Int,
    val rowFingerprint: String,
    val rawIndustryName: String,
    val normalizedSourceName: String,
    val rawAmountText: String?,
    val amountKrw: BigInteger?,
    val rawRepresentativeLicense: String?,
    val representativeLicense: Boolean?,
    val mappingStatus: ProcurementCompanyReportMappingStatus,
    val targetIndustryId: Long?,
    val industryReferenceMappingId: Long?,
    val resolvedDisplaySubcategoryName: String?,
) {
    /** 원문 업종·금액이 문자열 출력으로 노출되지 않게 한다. */
    override fun toString(): String =
        "ProcurementCompanyCapabilityObservation(sourceRowNumber=$sourceRowNumber, mappingStatus=$mappingStatus, raw=[REDACTED])"
}

/** snapshot company에 속하는 기업 인증 관측이다. */
data class ProcurementCompanyCertificationObservation(
    val sourceRowNumber: Int,
    val type: ProcurementCompanyCertificationType,
    val rawValue: String,
    val status: ProcurementCompanyCertificationStatus,
) {
    /** 인증 원문이 문자열 출력으로 노출되지 않게 한다. */
    override fun toString(): String =
        "ProcurementCompanyCertificationObservation(sourceRowNumber=$sourceRowNumber, type=$type, status=$status, raw=[REDACTED])"
}
