package kr.co.mate.mate_api.domain.company.entity

import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import kr.co.mate.mate_api.domain.common.vo.Address
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.company.enums.CompanyType
import kr.co.mate.mate_api.domain.company.enums.EmployeeScale
import kr.co.mate.mate_api.global.common.BaseEntity
import org.hibernate.annotations.SQLRestriction
import java.time.Clock
import java.time.Year

@Entity
@Table(name = "companies")
@SQLRestriction("deleted_at IS NULL")
class Company(
    type: CompanyType,
    companyName: String,
    businessNumber: BusinessNumber,
    representativeName: String,
    logoUrl: String? = null,
    address: Address? = null,
    employeeScale: EmployeeScale? = null,
    establishedYear: Int? = null,
    website: String? = null,
) : BaseEntity() {
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    val type: CompanyType = type

    @Column(nullable = false, length = 50)
    val companyName: String = companyName

    @Embedded
    val businessNumber: BusinessNumber = businessNumber

    @Column(nullable = false, length = 20)
    val representativeName: String = representativeName

    @Column(length = 255)
    val logoUrl: String? = logoUrl

    @Embedded
    val address: Address? = address

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    val employeeScale: EmployeeScale? = employeeScale

    @Column(name = "established_year")
    val establishedYear: Int? = establishedYear

    @Column(length = 255)
    val website: String? = website

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null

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
        return (Year.now(clock).value - establishedYear!!).coerceAtLeast(0)
    }
}
