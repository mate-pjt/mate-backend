package kr.co.mate.mate_api.application.port.input.adminauth

import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthStartResult
import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.global.exception.ErrorCode
import java.time.OffsetDateTime

/** 운영자가 자기 Google 계정으로 관리자 화면에 로그인한다. 사용자 로그인과 시도·세션을 공유하지 않는다. */
interface AdminLoginUseCase {
    /**
     * 관리자 로그인 시도를 저장하고 관리자 콜백 주소를 담은 Google 이동 주소를 만든다.
     * @param returnTo 로그인 뒤 관리자 화면 안에서 이동할 경로. 없거나 안전하지 않으면 관리자 첫 화면(/)이다.
     * @return 시도 ID, Google 이동 주소, 브라우저 확인용 비밀값과 시도 만료 시각
     * @throws kr.co.mate.mate_api.global.exception.MateException 관리자 로그인이 설정되지 않은 서버이면 ADMIN_LOGIN_NOT_CONFIGURED
     */
    fun start(returnTo: String?): GoogleOAuthStartResult

    /**
     * Google 콜백을 확인하고, 확인된 이메일이 사용 중인 관리자 계정이면 관리자 세션을 발급한다.
     *
     * 시도는 한 번만 처리하며, 실패하면 시도를 다시 쓸 수 없게 끝낸다. 실패해도 예외 대신 Failed를 돌려줘
     * 화면이 관리자 로그인 화면에서 오류 코드를 보여 주게 한다.
     * @param command Google이 돌려준 code·state·오류와 시도 ID별 브라우저 확인값
     * @return 세션과 이동 경로, 또는 화면에 보여 줄 오류 코드
     * @throws kr.co.mate.mate_api.global.exception.MateException 관리자 로그인이 설정되지 않은 서버이면 ADMIN_LOGIN_NOT_CONFIGURED
     */
    fun complete(command: GoogleOAuthCallbackCommand): AdminLoginResult
}

/** 관리자 로그인 콜백의 결과다. */
sealed interface AdminLoginResult {
    /**
     * 관리자 세션을 발급했다.
     * @property sessionToken 브라우저 HttpOnly 쿠키에만 담을 세션 원문
     * @property expiresAt 세션 절대 만료 시각
     * @property returnTo 로그인 뒤 관리자 화면 안에서 이동할 경로
     */
    class LoggedIn(
        val sessionToken: String,
        val expiresAt: OffsetDateTime,
        val returnTo: String,
    ) : AdminLoginResult {
        /** 세션 원문이 로그에 남지 않게 한다. */
        override fun toString(): String = "LoggedIn(sessionToken=[REDACTED], expiresAt=$expiresAt, returnTo=$returnTo)"
    }

    /** 로그인하지 못했다. errorCode.code를 관리자 로그인 화면에 그대로 넘긴다. */
    data class Failed(
        val errorCode: ErrorCode,
    ) : AdminLoginResult
}

/** 관리자 세션 쿠키로 요청한 운영자를 확인하고 로그아웃한다. */
interface AdminSessionUseCase {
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
