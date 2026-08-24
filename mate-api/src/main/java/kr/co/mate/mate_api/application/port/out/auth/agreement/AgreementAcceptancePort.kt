package kr.co.mate.mate_api.application.port.out.auth.agreement

import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import java.time.OffsetDateTime

/** Account가 수락한 당시 약관 code·version 증거를 추가하는 저장 경계다. */
fun interface AgreementAcceptancePort {
    /** 한 Account의 필수 약관 수락 증거를 같은 시각으로 일괄 저장한다. */
    fun insertAll(commands: List<AgreementAcceptanceInsertCommand>)
}

/** 변경하지 않을 Account별 약관 수락 증거다. */
data class AgreementAcceptanceInsertCommand(
    val accountId: Long,
    val code: AgreementCode,
    val version: String,
    val acceptedAt: OffsetDateTime,
)
