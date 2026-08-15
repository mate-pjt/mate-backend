package kr.co.mate.mate_api.domain.companyprofile.industry

/** 회사 업종 확정값의 승인 출처다. */
enum class CompanyIndustryValueSource {
    USER_CONFIRMED,
    AUTO_INITIAL,
    ADMIN_ACCEPTED_EXTERNAL,
}

/** 기존 company_industries active row의 proposal 비교용 typed 모델이다. */
data class CompanyIndustryMembershipCurrent(
    val id: Long,
    val industryId: Long,
    val isPrimary: Boolean,
    val valueSource: CompanyIndustryValueSource,
    val version: Long,
) {
    init {
        require(id > 0L && industryId > 0L) { "Company industry identity must be positive" }
        require(version > 0L) { "Company industry version must be positive" }
    }
}

/** 회사 업종 대표 선택을 없음과 정보 부족까지 구분하는 확정 상태다. */
enum class CompanyIndustryRepresentativeStatus {
    SELECTED,
    NONE,
    UNDETERMINED,
}

/** 기존 대표 상태와 optimistic version을 함께 잠그는 typed 모델이다. */
data class CompanyIndustryRepresentativeCurrent(
    val status: CompanyIndustryRepresentativeStatus,
    val selectedCompanyIndustryId: Long?,
    val selectedIndustryId: Long?,
    val version: Long,
) {
    init {
        require(version > 0L) { "Representative state version must be positive" }
        require(
            (
                status == CompanyIndustryRepresentativeStatus.SELECTED &&
                    selectedCompanyIndustryId != null &&
                    selectedIndustryId != null
            ) ||
                (
                    status != CompanyIndustryRepresentativeStatus.SELECTED &&
                        selectedCompanyIndustryId == null &&
                        selectedIndustryId == null
                ),
        ) { "Representative state selection shape is invalid" }
    }
}
