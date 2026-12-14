package kr.co.mate.mate_api.application.port.out.companyregistration

import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import java.time.OffsetDateTime
import java.util.UUID

/** 미인증 회사 등록과 동일 요청 재시도에 사용할 회사 기본정보 주소와 확인 시각을 읽는다. */
fun interface UnverifiedCompanyRegionSourceQueryPort {
    /**
     * 본인 연결의 등록용 기본정보를 읽는다. 폐업은 기본정보나 수집 완료를 기다리지 않고 반환한다.
     *
     * @param accountId 등록 또는 재시도하는 계정
     * @param connectionId 이 계정이 사업자번호로 만든 연결
     * @return 등록·재시도에 쓸 정보. 대상이 없거나 국세청 미확인 활성 연결의 수집이 끝나지 않았으면 null
     */
    fun find(
        accountId: Long,
        connectionId: UUID,
    ): UnverifiedCompanyRegionSource?
}

/** 지역 계산에 사용한 주소가 등록 transaction까지 같은 값인지 확인하기 위한 최소 원본이다. */
class UnverifiedCompanyRegionSource(
    val baseAddress: String?,
    val observedAt: OffsetDateTime?,
    val businessClosed: Boolean = false,
    /** 등록 전까지 국세청 상태를 확인하지 못한 활성 연결에만 존재한다. */
    val statusCheck: SignupBusinessStatusCheck? = null,
) {
    override fun toString(): String = "UnverifiedCompanyRegionSource(observedAt=$observedAt, values=[REDACTED])"
}

/** 국세청에 보낼 번호와 그 결과를 저장할 본인 가입 작업을 묶는다. */
class SignupBusinessStatusCheck(
    val accountId: Long,
    val connectionId: UUID,
    val runId: UUID,
    val businessNumber: String,
) {
    override fun toString(): String = "SignupBusinessStatusCheck([REDACTED])"
}

/** 외부 응답이 도착할 때도 같은 가입 연결이 유효한 경우에만 미확인 상태를 보완한다. */
fun interface MissingSignupBusinessStatusWritePort {
    /**
     * 최초 확인 결과를 등록 요청과 별도로 저장해 폐업으로 등록이 거절돼도 다음 조회에서 확인할 수 있게 한다.
     *
     * @param target 외부 조회를 시작할 때 확인한 계정·연결·번호·작업
     * @param status 국세청이 확인한 계속·휴업·폐업 상태
     * @return 저장에 성공하면 true, 이미 확인됐거나 대상이 바뀌었으면 false
     */
    fun saveIfCurrent(
        target: SignupBusinessStatusCheck,
        status: NtsBusinessStatus,
    ): Boolean
}
