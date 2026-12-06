package kr.co.mate.mate_api.application.port.input.adminauth

import kr.co.mate.mate_api.domain.adminaccount.AdminAccount
import kr.co.mate.mate_api.domain.adminauth.AdminPasswordRule

/**
 * 관리자 아이디(이메일)·비밀번호 로그인과 첫 비밀번호 설정이다.
 *
 * 실패도 예외가 아니라 결과 값으로 돌려준다. 실패 횟수·잠금·시도 기록이 같은 거래에서 commit되어야 하기 때문이다.
 */
interface AdminLoginUseCase {
    /**
     * 영구 비밀번호로 로그인하고 관리자 세션을 발급한다.
     * 없는 아이디, 비밀번호 없음, 틀린 비밀번호, 사용 중지, 잠김은 모두 같은 [AdminLoginOutcome.Failed]다.
     * 비밀번호가 맞았을 때만 [AdminLoginOutcome.PasswordChangeRequired]·[AdminLoginOutcome.TemporaryExpired]로 구분한다.
     * @param loginId 사용자가 입력한 그대로의 아이디. 앞뒤 공백 제거·소문자로만 바꿔 찾는다
     * @param password 입력한 비밀번호 원문
     * @param clientIp 신뢰 프록시 설정을 거친 요청 주소
     * @return 로그인 결과
     */
    fun login(
        loginId: String,
        password: String,
        clientIp: String,
    ): AdminLoginOutcome

    /**
     * 임시 비밀번호를 확인한 뒤 새 영구 비밀번호로 바꾸고 바로 로그인한다. PASSWORD_CHANGED 이력을 남긴다.
     * @param loginId 사용자가 입력한 그대로의 아이디
     * @param temporaryPassword 최고 관리자에게 받은 임시 비밀번호
     * @param newPassword 새로 정한 비밀번호
     * @param clientIp 신뢰 프록시 설정을 거친 요청 주소
     * @return 로그인 결과. 새 비밀번호가 규칙에 맞지 않으면 [AdminLoginOutcome.PolicyViolation]이며 아무것도 바꾸지 않는다
     */
    fun completeInitialPassword(
        loginId: String,
        temporaryPassword: String,
        newPassword: String,
        clientIp: String,
    ): AdminLoginOutcome

    /**
     * 로그인한 관리자가 지금 비밀번호를 확인한 뒤 새 비밀번호로 바꾼다.
     * 그 계정의 열린 세션을 모두 끝내고 새 세션 하나를 발급한다(다른 기기는 로그아웃된다). PASSWORD_CHANGED 이력을 남긴다.
     * 지금 비밀번호를 틀리면 로그인과 같은 실패 횟수를 늘리고, 그 횟수가 commit되도록 결과 값으로 돌려준다.
     * @param loginId 세션으로 확인한 관리자 이메일
     * @param currentPassword 지금 비밀번호
     * @param newPassword 새 비밀번호
     * @return 변경 결과
     * @throws MateException 계정이 사라졌거나 사용 중지됐으면 UNAUTHORIZED
     */
    fun changePassword(
        loginId: String,
        currentPassword: String,
        newPassword: String,
    ): AdminPasswordChangeOutcome
}

/** 비밀번호 변경 결과다. 입력 adapter가 이것을 HTTP 응답으로 바꾼다. */
sealed interface AdminPasswordChangeOutcome {
    /** 바꿨다. 이 브라우저는 새 세션으로 이어서 쓴다. */
    class Changed(
        val session: AdminLoginSession,
    ) : AdminPasswordChangeOutcome

    /** 지금 비밀번호가 틀렸다. 실패 횟수가 하나 늘었다. */
    data object CurrentPasswordMismatch : AdminPasswordChangeOutcome

    /** 실패가 쌓여 잠겨 있다. 잠금이 풀릴 때까지의 초다. */
    data class Locked(
        val retryAfterSeconds: Long,
    ) : AdminPasswordChangeOutcome

    /** 새 비밀번호가 규칙을 어겼다. 아무것도 바꾸지 않았다. */
    data class PolicyViolation(
        val rule: AdminPasswordRule,
    ) : AdminPasswordChangeOutcome
}

/** 관리자 로그인 결과다. 입력 adapter가 이것을 HTTP 응답으로 바꾼다. */
sealed interface AdminLoginOutcome {
    /** 로그인 성공. 세션 원문은 쿠키로만 내보낸다. */
    class Succeeded(
        val session: AdminLoginSession,
        val account: AdminAccount,
    ) : AdminLoginOutcome

    /** 아이디나 비밀번호가 틀렸거나 로그인할 수 없는 계정. 어느 경우인지 밝히지 않는다. */
    data object Failed : AdminLoginOutcome

    /** 비밀번호는 맞았지만 임시 비밀번호라 새 비밀번호를 정해야 한다. */
    data object PasswordChangeRequired : AdminLoginOutcome

    /** 비밀번호는 맞았지만 임시 비밀번호가 만료됐다. */
    data object TemporaryExpired : AdminLoginOutcome

    /** 같은 IP에서 실패가 너무 많아 잠시 막았다. */
    data class RateLimited(
        val retryAfterSeconds: Long,
    ) : AdminLoginOutcome

    /** 새 비밀번호가 규칙을 어겼다. */
    data class PolicyViolation(
        val rule: AdminPasswordRule,
    ) : AdminLoginOutcome
}
