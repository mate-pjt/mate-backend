package kr.co.mate.mate_api.adapter.input.web.auth.agreement

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.auth.socialsignup.RequiredAgreementResponse
import kr.co.mate.mate_api.adapter.input.web.auth.socialsignup.toResponse
import kr.co.mate.mate_api.application.port.input.auth.agreement.AgreementTermQueryUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 이용약관·개인정보 처리방침 화면이 로그인 없이 읽을 현재 약관 전문을 제공한다. */
@Tag(name = "약관 조회 API", description = "로그인하지 않은 사람도 볼 수 있는 현재 약관 전문을 조회한다.")
@RestController
@RequestMapping("/api/v1/agreement-terms")
class AgreementTermController(
    private val useCase: AgreementTermQueryUseCase,
) {
    /**
     * 현재 필수 약관을 가입 화면과 같은 응답 모양으로 반환한다.
     * @return 코드·버전·제목·전문 목록. 전문이 아직 없으면 그 항목의 content가 null로 내려간다.
     */
    @Operation(summary = "현재 필수 약관 전문 조회", description = "현재 필수 약관의 코드, 버전, 제목, 전문(평문)을 조회한다.")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getCurrentAgreementTerms(): ResponseEntity<CommonResponse<List<RequiredAgreementResponse>>> =
        ResponseEntity.ok(CommonResponse.success(useCase.getCurrentRequiredTerms().map { it.toResponse() }))
}
