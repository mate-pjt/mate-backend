package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatus
import java.util.UUID

/** 가입 연결마다 한 번 확인한 사업자 상태를 보강 작업과 함께 저장한다. */
fun interface SignupBusinessStatusWritePort {
    /**
     * 현재 잠근 가입 보강 작업에 국세청 응답으로 확인한 상태만 기록한다.
     *
     * @param runId 가입 연결의 보강 작업 식별자
     * @param status 국세청이 확인한 계속·휴업·폐업 상태
     */
    fun saveBusinessStatus(
        runId: UUID,
        status: NtsBusinessStatus,
    )
}
