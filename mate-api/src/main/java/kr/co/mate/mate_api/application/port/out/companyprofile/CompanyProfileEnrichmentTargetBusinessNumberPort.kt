package kr.co.mate.mate_api.application.port.out.companyprofile

/** 보강을 시작할 때 고정한 번호와 가입 작업에 이미 저장된 국세청 상태 유무를 읽는다. */
fun interface CompanyProfileEnrichmentTargetBusinessNumberPort {
    /** 삭제되거나 연결이 끊긴 대상은 null로 반환하며 값은 로그에 노출하지 않는다. */
    fun findFor(claim: CompanyProfileEnrichmentStepClaim): CompanyProfileEnrichmentTargetBusinessNumber?
}

/** worker 메모리 안에서만 사용하고 문자열 표현은 차단한 exact 조회 식별자다. */
class CompanyProfileEnrichmentTargetBusinessNumber(
    val value: String,
    val hasBusinessStatus: Boolean = false,
) {
    init {
        require(value.matches(BUSINESS_NUMBER)) { "Enrichment target business number must contain ten digits" }
    }

    override fun toString(): String = "CompanyProfileEnrichmentTargetBusinessNumber([REDACTED])"

    private companion object {
        val BUSINESS_NUMBER = Regex("^[0-9]{10}$")
    }
}
