package kr.co.mate.mate_api.domain.auth.enums

enum class AccountLoginSessionRevokeReason {
    USER_LOGOUT,
    REPLACED_BY_NEW_LOGIN,
    REFRESH_TOKEN_MISMATCH,
    REFRESH_TOKEN_EXPIRED,
    ACCOUNT_SUSPENDED,
    ACCOUNT_WITHDRAWN,
}
