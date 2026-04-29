package kr.co.mate.mate_api.domain.company.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import kr.co.mate.mate_api.domain.common.vo.Address;
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber;
import kr.co.mate.mate_api.domain.company.enums.CompanyType;
import kr.co.mate.mate_api.domain.company.enums.EmployeeScale;
import kr.co.mate.mate_api.global.common.BaseEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

import java.time.Clock;
import java.time.Year;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "companies")
@SQLRestriction("deleted_at IS NULL")
public class Company extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CompanyType type;

    @Column(nullable = false, length = 50)
    private String companyName;

    @Embedded
    private BusinessNumber businessNumber;

    @Column(nullable = false, length = 20)
    private String representativeName;

    @Column(length = 255)
    private String logoUrl;

    @Embedded
    private Address address;

    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private EmployeeScale employeeScale; 

    @Column(name = "established_year")
    private Integer establishedYear;

    @Column(length = 255)
    private String website;

    @Builder
    private Company(CompanyType type, String companyName, BusinessNumber businessNumber, String representativeName, 
                    String logoUrl, Address address, EmployeeScale employeeScale, 
                    Integer establishedYear, String website) {
        this.type = type;
        this.companyName = companyName;
        this.businessNumber = businessNumber;
        this.representativeName = representativeName;
        this.logoUrl = logoUrl;
        this.address = address;
        this.employeeScale = employeeScale;
        this.establishedYear = establishedYear;
        this.website = website;
    }

    /**
     * 업력(년 수)을 계산합니다.
     * 설립 연도가 없는 경우 null을 반환합니다.
     *
     * @param clock 시간 기준 (테스트 시 Clock.fixed()로 고정 가능)
     */
    public Integer calculateBusinessYears(Clock clock) {
        if (establishedYear == null) {
            return null;
        }
        return Year.now(clock).getValue() - establishedYear;
    }
}
