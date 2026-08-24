package kr.co.mate.mate_api.domain.auth.enums

/** Google callback 이후 Account 생성 전 가입 거래의 일회용 lifecycle이다. */
enum class SocialSignupStatus {
    PENDING,
    CONSUMED,
    FAILED,
    REPLACED,
}
