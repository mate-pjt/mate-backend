package kr.co.mate.mate_api.application.port.input.adminauth

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import java.time.OffsetDateTime

/** 관리자 세션을 발급하고, 세션 쿠키로 요청한 운영자를 확인하고, 로그아웃한다. 사용자 로그인 세션과 표·쿠키를 공유하지 않는다. */
interface AdminSessionUseCase {
    /**
     * 이메일이 사용 중인 관리자 계정이면 새 관리자 세션을 저장한다.
     * 계정 확인과 세션 저장을 한 거래로 묶고, 호출한 쪽 거래가 있으면 그 거래에 합류한다.
     * @param email 비밀번호 확인을 마친 로그인 이메일(앞뒤 공백을 지우고 소문자로 바꾼 값)
     * @return 발급한 세션 원문과 만료 시각. 사용 중인 관리자 계정이 아니면 null이며 아무것도 저장하지 않는다.
     */
    fun issue(email: String): AdminLoginSession?

    /**
     * 세션 쿠키 원문으로 지금 쓸 수 있는 관리자 계정을 찾는다. 역할과 사용 상태는 요청마다 새로 읽는다.
     * @param sessionToken 브라우저가 보낸 세션 쿠키 원문
     * @return 사용 중인 관리자 계정. 형식이 틀리거나 만료·로그아웃됐거나 계정이 사용 중지됐으면 null
     */
    fun authenticate(sessionToken: String): AdminAccount?

    /**
     * 세션을 끝낸다. 쿠키가 없거나 이미 끝난 세션이어도 오류 없이 끝난다.
     * @param sessionToken 브라우저가 보낸 세션 쿠키 원문. 없을 수 있다.
     */
    fun logout(sessionToken: String?)
}

/** 새로 발급한 관리자 세션 원문과 절대 만료 시각이다. */
class AdminLoginSession(
    val token: String,
    val expiresAt: OffsetDateTime,
) {
    /** 세션 원문이 로그에 남지 않게 한다. */
    override fun toString(): String = "AdminLoginSession(token=[REDACTED], expiresAt=$expiresAt)"
}
