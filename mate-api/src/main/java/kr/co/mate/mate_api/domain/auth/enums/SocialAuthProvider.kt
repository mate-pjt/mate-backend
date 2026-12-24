package kr.co.mate.mate_api.domain.auth.enums

/** Account 로그인 identity를 발급한 외부 인증 제공자를 구분한다. */
enum class SocialAuthProvider {
    GOOGLE,
    NAVER,
    ;

    companion object {
        /**
         * 회사 초대·소속 신청에 쓸 이메일을 고르는 순서다. 앞선 제공자의 이메일이 있으면 뒤의 이메일은 쓰지 않는다.
         * Google은 이메일 소유를 확인한 값만 주지만 네이버는 확인 여부를 알려주지 않으므로 Google을 먼저 쓴다.
         */
        val MEMBERSHIP_EMAIL_PRIORITY = listOf(GOOGLE, NAVER)
    }
}
