package kr.co.mate.mate_api.application.port.out.auth

import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterInsertCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AuthRateLimitCounterUpdateCommand
import kr.co.mate.mate_api.application.port.out.auth.result.AuthRateLimitCounterRecord
import kr.co.mate.mate_api.domain.auth.enums.AuthRateLimitScope

/** 이메일·IP 원문을 HMAC으로 익명화한 값별로 인증 요청 횟수를 저장하고 잠근다. */
interface AuthRateLimitPort {
    /** counter가 없으면 생성한 뒤 제한 판정 transaction 동안 해당 행을 잠근다. */
    fun findOrCreateForUpdate(command: AuthRateLimitCounterInsertCommand): AuthRateLimitCounterRecord

    /** 제한 종류와 익명화된 이메일·IP 값으로 현재 요청 횟수를 조회한다. */
    fun find(
        scope: AuthRateLimitScope,
        subjectDigest: String,
    ): AuthRateLimitCounterRecord?

    /** 잠근 counter의 window와 횟수를 갱신한다. */
    fun update(command: AuthRateLimitCounterUpdateCommand): Boolean
}
