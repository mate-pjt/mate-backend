package kr.co.mate.mate_api.domain.adminaccount

import java.time.OffsetDateTime

/** 관리자 화면에서 쓸 수 있는 범위. SUPER_ADMIN만 관리자 계정을 추가·변경하고, OPERATOR는 그 밖의 모든 관리자 화면을 쓴다. */
enum class AdminRole { SUPER_ADMIN, OPERATOR }

/** 관리자 계정의 사용 상태. ACTIVE만 로그인할 수 있고 DISABLED는 기록을 남긴 채 접근만 막는다. */
enum class AdminAccountStatus { ACTIVE, DISABLED }

/**
 * 관리자 계정 변경 이력의 종류. 한 번의 변경 요청에서 역할과 상태가 함께 바뀌면 항목마다 한 건씩 남긴다.
 * 비밀번호 사건은 원문·해시 없이 종류만 남긴다.
 */
enum class AdminAccountAction { CREATED, ROLE_CHANGED, STATUS_CHANGED, TEMPORARY_PASSWORD_ISSUED, PASSWORD_CHANGED }

/**
 * 관리자 화면 로그인을 허용한 운영자 한 명이다.
 *
 * @property email 앞뒤 공백을 지우고 소문자로 바꾼 이메일. 관리자 로그인 아이디로 쓴다
 * @property createdBy 계정을 추가한 인증 주체의 이름
 */
data class AdminAccount(
    val id: Long,
    val email: String,
    val role: AdminRole,
    val status: AdminAccountStatus,
    val createdBy: String,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    /** 관리자 계정을 관리할 수 있는 사람인지 뜻한다. 이런 계정이 한 명도 없으면 아무도 관리자를 추가할 수 없다. */
    val isActiveSuperAdmin: Boolean
        get() = role == AdminRole.SUPER_ADMIN && status == AdminAccountStatus.ACTIVE
}
