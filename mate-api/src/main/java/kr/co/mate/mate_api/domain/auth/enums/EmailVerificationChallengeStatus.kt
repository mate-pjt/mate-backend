package kr.co.mate.mate_api.domain.auth.enums

enum class EmailVerificationChallengeStatus {
    PENDING_SEND,
    SENT,
    VERIFIED,
    SEND_FAILED,
    SUPERSEDED,
    EXPIRED,
    LOCKED,
}
