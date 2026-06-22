package kr.co.mate.mate_api.domain.company.entity

import kr.co.mate.mate_api.domain.common.vo.Address
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.company.enums.EmployeeScale
import java.time.Clock
import java.time.Year

class Company(
    val type: CompanyType,
    val companyName: String,
    val businessNumber: BusinessNumber,
    val representativeName: String,
    val logoUrl: String? = null,
    val address: Address? = null,
    val employeeScale: EmployeeScale? = null,
    val establishedYear: Int? = null,
    val website: String? = null,
) {
    /**
     * 업력(년 수)을 계산합니다.
     * 설립 연도가 없는 경우 null을 반환합니다.
     *
     * @param clock 시간 기준 (테스트 시 Clock.fixed()로 고정 가능)
     */
    fun calculateBusinessYears(clock: Clock): Int? {
        if (establishedYear == null) {
            return null
        }
        return (Year.now(clock).value - establishedYear).coerceAtLeast(0)
    }
}
