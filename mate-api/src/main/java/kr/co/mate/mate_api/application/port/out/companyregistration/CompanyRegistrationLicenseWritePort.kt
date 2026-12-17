package kr.co.mate.mate_api.application.port.out.companyregistration

/** 평가액을 모르는 등록자의 답변을 회사 단위로 저장한다. */
fun interface CompanyRegistrationLicenseWritePort {
    /**
     * @param companyId 등록 트랜잭션에서 생성 또는 잠금 처리한 회사 ID
     * @param representativeLicense 대표 면허 보유 여부
     * @return 삭제되지 않은 대상 회사에 답변을 저장했으면 true
     */
    fun save(
        companyId: Long,
        representativeLicense: Boolean,
    ): Boolean
}
