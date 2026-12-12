package kr.co.mate.mate_api.application.port.out.account

import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationStateRecord
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import java.time.OffsetDateTime

interface AccountPort {
    /** 신규 Account를 저장한다. */
    fun insert(command: AccountInsertCommand): AccountRecord

    /** soft-delete되지 않은 Account 전체 저장 모델을 ID로 조회한다. */
    fun findById(accountId: Long): AccountRecord?

    /** access 검증에 필요한 Account 상태 최소 컬럼만 ID로 조회한다. */
    fun findAuthenticationStateById(accountId: Long): AccountAuthenticationStateRecord?

    /** Account 상태 변경 transaction을 위해 전체 저장 모델을 잠금 조회한다. */
    fun findByIdForUpdate(accountId: Long): AccountRecord?

    /**
     * 계정 상태 변경과 개인 자료 저장을 직렬화하되 외래 키 검사는 허용한다.
     *
     * @param accountId 잠글 계정
     * @return 활성 계정을 잠갔으면 참
     */
    fun lockActiveAccount(accountId: Long): Boolean

    /** 예상 상태가 일치할 때만 Account 상태를 변경한다. */
    fun updateStatus(
        accountId: Long,
        expected: AccountStatus,
        next: AccountStatus,
        updatedAt: OffsetDateTime,
    ): Boolean
}
