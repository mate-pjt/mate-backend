package kr.co.mate.mate_api.domain.companyregistration

/** 회사 등록 또는 connection 생성 payload의 canonical SHA-256이다. */
@JvmInline
value class CompanyOnboardingRequestDigest(
    val value: String,
) {
    init {
        require(SHA256_PATTERN.matches(value)) { "Company onboarding request digest must be lowercase SHA-256" }
    }

    override fun toString(): String = "[REDACTED]"

    private companion object {
        val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
    }
}

/** 사용자가 확인하는 회사 profile이며 대표자명과 사업자번호는 포함하지 않는다. */
class CompanyRegistrationConfirmedProfile(
    companyName: String,
    baseAddress: String?,
    detailAddress: String?,
    telephoneNumber: String?,
) {
    val companyName: String = normalizeRequired(companyName)
    val baseAddress: String? = normalizeOptional(baseAddress)
    val detailAddress: String? = normalizeOptional(detailAddress)
    val telephoneNumber: String? = normalizeOptional(telephoneNumber)

    init {
        require(this.companyName.length <= 200) { "Company name exceeds proposal storage limit" }
        require(this.baseAddress == null || this.baseAddress.length <= 500) {
            "Base address exceeds proposal storage limit"
        }
        require(this.detailAddress == null || this.detailAddress.length <= 500) {
            "Detail address exceeds proposal storage limit"
        }
        require(this.telephoneNumber == null || this.telephoneNumber.length <= 30) {
            "Phone number exceeds proposal storage limit"
        }
    }

    /** 회사 식별 정보를 진단 문자열에 노출하지 않는다. */
    override fun toString(): String = "CompanyRegistrationConfirmedProfile(values=[REDACTED])"

    private fun normalizeRequired(value: String): String = value.trim().also { require(it.isNotEmpty()) { "Company name is required" } }

    private fun normalizeOptional(value: String?): String? = value?.trim()?.takeIf(String::isNotEmpty)
}
