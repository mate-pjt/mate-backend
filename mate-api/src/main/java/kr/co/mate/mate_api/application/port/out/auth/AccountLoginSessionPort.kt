package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AccountLoginSessionRecord
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import java.util.UUID

/** Account 로그인 session을 저장하고 단일 WEB session 교체를 위해 잠근다. */
interface AccountLoginSessionPort {
    /** 신규 Account 로그인 session을 저장한다. */
    fun insert(command: AccountLoginSessionInsertCommand): AccountLoginSessionRecord

    /** 로그인 session을 ID로 조회한다. */
    fun findById(sessionId: UUID): AccountLoginSessionRecord?

    /** refresh·logout transaction을 위해 session을 잠금 조회한다. */
    fun findByIdForUpdate(sessionId: UUID): AccountLoginSessionRecord?

    /** 새 로그인 transaction에서 만료 정리 전의 미폐기 client session을 잠금 조회한다. */
    fun findUnrevokedByAccountAndClientForUpdate(
        accountId: Long,
        clientType: AuthClientType,
    ): AccountLoginSessionRecord?

    /** 잠근 session의 refresh 회전 또는 폐기 값을 갱신한다. */
    fun update(command: AccountLoginSessionUpdateCommand): Boolean
}
