package kr.co.mate.mate_api.domain.member.enums;

public enum MemberStatus {
    ACTIVE,    // 활성
    PENDING,   // 가입 대기 (이메일 미인증 등)
    INACTIVE,  // 비활성 (휴면)
    SUSPENDED  // 정지
}
