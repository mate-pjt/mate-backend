package kr.co.mate.mate_api.application.service.auth.agreement

import kr.co.mate.mate_api.application.port.input.auth.agreement.AgreementTermQueryUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.RequiredAgreementResult
import kr.co.mate.mate_api.application.port.out.auth.agreement.AgreementTermPort
import org.springframework.stereotype.Service

/** 가입 화면과 같은 DB 행을 읽어 공개 약관 화면이 가입 때와 다른 글을 보여 주지 않게 한다. */
@Service
class AgreementTermQueryService(
    private val terms: AgreementTermPort,
) : AgreementTermQueryUseCase {
    override fun getCurrentRequiredTerms(): List<RequiredAgreementResult> =
        terms.findCurrentRequired().map { RequiredAgreementResult(it.code, it.version, it.title, it.content) }
}
