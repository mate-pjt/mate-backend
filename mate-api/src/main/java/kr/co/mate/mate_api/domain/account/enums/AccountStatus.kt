package kr.co.mate.mate_api.domain.account.enums

import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException

enum class AccountStatus {
    ACTIVE,
    SUSPENDED,
    WITHDRAWN,
    ;

    fun canTransitionTo(next: AccountStatus): Boolean =
        when (this) {
            ACTIVE -> next == SUSPENDED || next == WITHDRAWN
            SUSPENDED -> next == ACTIVE || next == WITHDRAWN
            WITHDRAWN -> false
        }

    fun requireTransitionTo(next: AccountStatus) {
        if (!canTransitionTo(next)) {
            throw MateException(
                AccountErrorCode.INVALID_STATUS_TRANSITION,
                "허용되지 않는 계정 상태 변경입니다. current=$this, next=$next",
            )
        }
    }
}
