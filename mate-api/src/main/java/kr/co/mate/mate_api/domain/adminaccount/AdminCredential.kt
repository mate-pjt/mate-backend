package kr.co.mate.mate_api.domain.adminaccount

import java.time.Duration

/** 관리자 비밀번호의 종류. TEMPORARY는 최고 관리자가 발급해 첫 로그인 때 바꿔야 하고, PERMANENT는 관리자가 직접 정한 비밀번호다. */
enum class AdminPasswordKind { TEMPORARY, PERMANENT }

/** 관리자 비밀번호 규칙 중 서버가 정하는 값이다. */
object AdminCredentialRules {
    /** 임시 비밀번호를 쓸 수 있는 기간. 전달 과정에서 새도 오래 쓰지 못하게 짧게 둔다. */
    val TEMPORARY_PASSWORD_VALIDITY: Duration = Duration.ofHours(24)
}
