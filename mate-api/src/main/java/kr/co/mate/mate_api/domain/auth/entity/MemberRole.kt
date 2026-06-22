package kr.co.mate.mate_api.domain.auth.entity

import kr.co.mate.mate_api.domain.member.entity.Member

class MemberRole(
    val member: Member,
    val role: Role,
)
