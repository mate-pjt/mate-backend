package kr.co.mate.mate_api.application.port.out.auth.agreement

import kr.co.mate.mate_api.domain.auth.enums.AgreementCode
import java.time.OffsetDateTime

/** 현재 필수 약관 code·version의 단일 DB 원천을 조회하는 경계다. */
interface AgreementTermPort {
    /** 가입 current 화면에 보여줄 현재 필수 약관을 조회한다. */
    fun findCurrentRequired(): List<AgreementTermRecord>

    /** 가입 완료 transaction 동안 현재 필수 약관 버전을 공유 잠금으로 고정한다. */
    fun findCurrentRequiredForShare(): List<AgreementTermRecord>
}

/** 현재 가입에서 수락해야 하는 약관 code·version과 표시 제목이다. */
data class AgreementTermRecord(
    val code: AgreementCode,
    val version: String,
    val title: String,
    val publishedAt: OffsetDateTime,
    val content: String? = null,
)
