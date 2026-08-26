package kr.co.mate.mate_api.application.port.out.companyregistration

import java.time.OffsetDateTime
import java.util.UUID

/** 미인증 회사 등록과 동일 요청 재시도에 사용할 회사 기본정보 주소와 확인 시각을 읽는다. */
fun interface UnverifiedCompanyRegionSourceQueryPort {
    /** 사용자 소유 번호 연결에 정상 확인된 회사 기본정보가 있고 등록 전 또는 완료 상태일 때 원본을 반환한다. */
    fun find(
        accountId: Long,
        connectionId: UUID,
    ): UnverifiedCompanyRegionSource?
}

/** 지역 계산에 사용한 주소가 등록 transaction까지 같은 값인지 확인하기 위한 최소 원본이다. */
class UnverifiedCompanyRegionSource(
    val baseAddress: String?,
    val observedAt: OffsetDateTime,
) {
    override fun toString(): String = "UnverifiedCompanyRegionSource(observedAt=$observedAt, values=[REDACTED])"
}
