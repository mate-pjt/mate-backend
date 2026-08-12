package kr.co.mate.mate_api.application.port.out.account.result

import kr.co.mate.mate_api.domain.account.enums.AccountStatus

/** access token 요청마다 확인할 계정 ID와 현재 상태만 제공한다. */
data class AccountAuthenticationStateRecord(
    val accountId: Long,
    val status: AccountStatus,
)
