package kr.co.mate.mate_api.domain.companyprofile

import java.math.BigDecimal

/** 회사 profile 수기 입력에서 DB와 API가 함께 지키는 보수적인 값 경계다. */
object CompanyProfileManualLimits {
    const val MIN_ASSESSMENT_YEAR = 1900
    const val MAX_SUBJECT_LENGTH = 200
    val MAX_CAPABILITY_AMOUNT: BigDecimal = BigDecimal("99999999999999999999")
}
