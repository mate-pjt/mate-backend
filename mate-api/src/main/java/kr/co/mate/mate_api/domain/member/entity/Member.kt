package kr.co.mate.mate_api.domain.member.entity

import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.common.vo.PhoneNumber
import kr.co.mate.mate_api.domain.company.entity.Company
import kr.co.mate.mate_api.domain.member.enums.MemberStatus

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
) {
    var company: Company = company
        protected set

    var email: Email = email
        protected set

    var password: String = password
        protected set

    var name: String = name
        protected set

    var phone: PhoneNumber = phone
        protected set

    var officePhone: PhoneNumber? = officePhone
        protected set

    var jobTitle: String? = jobTitle
        protected set

    var department: String? = department
        protected set

    var profileImageUrl: String? = profileImageUrl
        protected set

    var isEmailVerified: Boolean = isEmailVerified
        protected set

    var isTwoFactorEnabled: Boolean = isTwoFactorEnabled
        protected set

    var status: MemberStatus = status
        protected set
}
