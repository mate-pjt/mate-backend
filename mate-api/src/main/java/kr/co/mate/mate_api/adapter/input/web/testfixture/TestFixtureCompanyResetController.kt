package kr.co.mate.mate_api.adapter.input.web.testfixture

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.testfixture.response.TestFixtureCompanyResetResponse
import kr.co.mate.mate_api.adapter.input.web.testfixture.response.toResponse
import kr.co.mate.mate_api.application.port.input.testfixture.ResetTestFixtureCompaniesUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 테스트 서버에서만 열리는 테스트 회사 초기화 API다. 로그인한 계정이면 누구나 호출할 수 있다. */
@Tag(name = "테스트 회사 API", description = "테스트 서버 전용. 회사 등록 시나리오 시험용 테스트 회사")
@RestController
@RequestMapping("/api/v1/test-fixtures/company-resets")
@TestFixtureEnabled
class TestFixtureCompanyResetController(
    private val resetUseCase: ResetTestFixtureCompaniesUseCase,
) {
    /**
     * 테스트 사업자번호로 만든 회사와 가짜 증명서로 올린 서류를 모두 지운다.
     *
     * @return 지운 회사 수와 테이블별 삭제 건수
     */
    @Operation(
        summary = "테스트 회사 초기화",
        description =
            "테스트 서버 전용. 테스트 사업자번호(000으로 시작)의 회사·소속·등록 요청·합치기와 가짜 증명서로 올린 서류를 모두 지운다. " +
                "계정과 실제 회사는 지우지 않는다. 여러 번 불러도 되고, 지울 것이 없으면 0건을 돌려준다.",
    )
    @PostMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun reset(): ResponseEntity<CommonResponse<TestFixtureCompanyResetResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(resetUseCase.reset().toResponse()))
}
