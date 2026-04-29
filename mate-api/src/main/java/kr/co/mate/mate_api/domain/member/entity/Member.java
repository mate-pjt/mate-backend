package kr.co.mate.mate_api.domain.member.entity;

import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import kr.co.mate.mate_api.domain.common.vo.Email;
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber;
import kr.co.mate.mate_api.domain.company.entity.Company;
import kr.co.mate.mate_api.domain.member.enums.MemberStatus;
import kr.co.mate.mate_api.global.common.BaseEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "members")
@SQLRestriction("deleted_at IS NULL")
public class Member extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "company_id", nullable = false)
    private Company company;

    @Embedded
    private Email email;

    @Column(nullable = false)
    private String password;

    @Column(length = 255)
    private String profileImageUrl;

    @Column(nullable = false, length = 20)
    private String name;

    @Column(length = 30)
    private String jobTitle;

    @Column(length = 30)
    private String department;

    @Embedded
    @AttributeOverride(name = "value", column = @Column(name = "phone", nullable = false, length = 20))
    private PhoneNumber phone;

    @Embedded
    @AttributeOverride(name = "value", column = @Column(name = "office_phone", length = 20))
    private PhoneNumber officePhone;

    @Column(nullable = false)
    private boolean emailVerified; 

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemberStatus status; 

    @Column(nullable = false)
    private boolean twoFactorEnabled;

    @Builder
    private Member(Company company, Email email, String password, String name, String jobTitle, String department, 
                   PhoneNumber phone, PhoneNumber officePhone, String profileImageUrl) {
        this.company = company;
        this.email = email;
        this.password = password;
        this.name = name;
        this.jobTitle = jobTitle;
        this.department = department;
        this.phone = phone;
        this.officePhone = officePhone;
        this.profileImageUrl = profileImageUrl;
        this.emailVerified = false;
        this.twoFactorEnabled = false;
        this.status = MemberStatus.ACTIVE;
    }
}
