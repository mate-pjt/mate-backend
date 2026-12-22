package kr.co.mate.mate_api.adapter.input.web.testfixture

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.testfixture.response.TestFixtureCompanyResponse
import kr.co.mate.mate_api.adapter.input.web.testfixture.response.toResponse
import kr.co.mate.mate_api.application.port.input.testfixture.ListTestFixtureCompaniesUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 테스트 서버에서만 열리는 테스트 회사 시나리오 API다. 로그인한 계정이면 누구나 호출할 수 있다. */
@Tag(name = "테스트 회사 API", description = "테스트 서버 전용. 회사 등록 시나리오용 가짜 사업자번호 목록")
@RestController
@RequestMapping("/api/v1/test-fixtures/companies")
@TestFixtureEnabled
class TestFixtureCompanyController(
    private val listUseCase: ListTestFixtureCompaniesUseCase,
) {
    /**
     * 테스트 사업자번호 시나리오 전체를 돌려준다. 코드에 고정된 목록이라 캐시하지 않아도 매번 같다.
     *
     * @return 시나리오 순번 순서의 테스트 회사 목록
     */
    @Operation(summary = "테스트 회사 목록", description = "테스트 서버 전용. 입력하면 정해 둔 결과가 나오는 사업자번호와 기대 결과를 돌려준다.")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun list(): ResponseEntity<CommonResponse<List<TestFixtureCompanyResponse>>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(listUseCase.list().map { it.toResponse() }))
}
