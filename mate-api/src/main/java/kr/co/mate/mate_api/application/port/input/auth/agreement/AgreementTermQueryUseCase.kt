package kr.co.mate.mate_api.application.port.input.auth.agreement

import kr.co.mate.mate_api.application.port.input.auth.socialsignup.RequiredAgreementResult

/** 로그인 여부와 관계없이 지금 적용되는 필수 약관을 조회한다. */
interface AgreementTermQueryUseCase {
    /**
     * 가입할 때 동의를 받는 것과 같은 현재 버전의 약관을 코드 이름순으로 반환한다.
     * @return 현재 필수 약관 전체. 전문이 아직 등록되지 않은 약관은 content가 null이다.
     */
    fun getCurrentRequiredTerms(): List<RequiredAgreementResult>
}
