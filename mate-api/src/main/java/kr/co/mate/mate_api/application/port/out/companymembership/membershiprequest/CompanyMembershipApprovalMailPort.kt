package kr.co.mate.mate_api.application.port.out.companymembership.membershiprequest

import kr.co.mate.mate_api.domain.common.vo.Email

/** 회사 소속 승인이 확정된 신청자에게 결과를 안내한다. */
fun interface CompanyMembershipApprovalMailPort {
    /**
     * 승인 안내 메일 한 통을 발송한다.
     * @param recipient 승인 시점에 신청자 계정에 저장된 Google 또는 네이버 로그인 이메일
     * @param companyName 소속이 확정된 회사의 표시 이름
     * @throws IllegalStateException 메일 작성에 실패하거나 메일 서버 접수를 확인하지 못한 경우
     */
    fun send(
        recipient: Email,
        companyName: String,
    )
}
