package kr.co.mate.mate_api.domain.auth.enums

/** 완료되지 않은 가입 거래가 terminal 상태가 된 내부 사유다. */
enum class SocialSignupFailureReason {
    REPLACED_BY_NEW_AUTHORIZATION,
    CALLBACK_FINALIZATION_FAILED,
    TICKET_EXPIRED,
}
