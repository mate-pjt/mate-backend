package kr.co.mate.mate_api.domain.member.entity

import jakarta.persistence.AttributeOverride
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.domain.company.entity.Company
import kr.co.mate.mate_api.domain.member.enums.MemberStatus
import kr.co.mate.mate_api.global.common.BaseEntity
import org.hibernate.annotations.SQLRestriction

@Entity
@Table(name = "members")
@SQLRestriction("deleted_at IS NULL")
class Member(
    company: Company,
    email: Email,
    password: String,
    name: String,
    phone: PhoneNumber,
    officePhone: PhoneNumber? = null,
    jobTitle: String? = null,
    department: String? = null,
    profileImageUrl: String? = null,
    isEmailVerified: Boolean = false,
    isTwoFactorEnabled: Boolean = false,
    status: MemberStatus = MemberStatus.ACTIVE,
) : BaseEntity() {
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "company_id", nullable = false)
    var company: Company = company
        protected set

    @Embedded
    var email: Email = email
        protected set

    @Column(nullable = false)
    var password: String = password
        protected set

    @Column(nullable = false, length = 20)
    var name: String = name
        protected set

    @Embedded
    @AttributeOverride(name = "value", column = Column(name = "phone", nullable = false, length = 20))
    var phone: PhoneNumber = phone
        protected set

    @Embedded
    @AttributeOverride(name = "value", column = Column(name = "office_phone", length = 20))
    var officePhone: PhoneNumber? = officePhone
        protected set

    @Column(length = 30)
    var jobTitle: String? = jobTitle
        protected set

    @Column(length = 30)
    var department: String? = department
        protected set

    @Column(length = 255)
    var profileImageUrl: String? = profileImageUrl
        protected set

    @Column(name = "email_verified", nullable = false)
    var isEmailVerified: Boolean = isEmailVerified
        protected set

    @Column(name = "two_factor_enabled", nullable = false)
    var isTwoFactorEnabled: Boolean = isTwoFactorEnabled
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: MemberStatus = status
        protected set

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null
}
