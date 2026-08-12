package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.result.AccountPasswordHash
import kr.co.mate.mate_api.domain.auth.vo.AccountPassword
import kr.co.mate.mate_api.domain.auth.vo.LoginPassword

/** Account 전용 BCrypt 설정으로 비밀번호 원문을 hash하고 저장된 hash와 비교한다. */
interface PasswordCredentialPort {
    /** 정책 검증을 마친 비밀번호를 cost 12 BCrypt hash로 바꾼다. */
    fun hash(password: AccountPassword): AccountPasswordHash

    /** 로그인 정책과 credential 존재 여부에 따라 실제 또는 고정 dummy BCrypt 비교를 정확히 한 번 수행한다. */
    fun matchesForLogin(
        password: LoginPassword,
        expectedHash: String?,
    ): Boolean
}
