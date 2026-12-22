package kr.co.mate.mate_api.adapter.input.web.testfixture

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.testfixture.response.TestFixtureCertificateResponse
import kr.co.mate.mate_api.adapter.input.web.testfixture.response.toResponse
import kr.co.mate.mate_api.application.port.input.testfixture.GetTestFixtureCertificateFileUseCase
import kr.co.mate.mate_api.application.port.input.testfixture.ListTestFixtureCertificatesUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 테스트 서버에서만 열리는 가짜 사업자등록증명 API다. 로그인한 계정이면 누구나 호출할 수 있다. */
@Tag(name = "테스트 회사 API", description = "테스트 서버 전용. 사업자등록증명 인증 시나리오용 가짜 증명서")
@RestController
@RequestMapping("/api/v1/test-fixtures/certificates")
@TestFixtureEnabled
class TestFixtureCertificateController(
    private val listUseCase: ListTestFixtureCertificatesUseCase,
    private val fileUseCase: GetTestFixtureCertificateFileUseCase,
) {
    /**
     * 가짜 증명서 시나리오 전체를 돌려준다.
     *
     * @return 식별자 순서의 가짜 증명서 목록
     */
    @Operation(summary = "테스트 증명서 목록", description = "테스트 서버 전용. 올리면 정해 둔 판독·인증 결과가 나오는 가짜 사업자등록증명 목록")
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun list(): ResponseEntity<CommonResponse<List<TestFixtureCertificateResponse>>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(listUseCase.list().map { it.toResponse() }))

    /**
     * 가짜 증명서 PDF를 첨부 파일로 내려준다.
     *
     * @param certificateId 목록의 증명서 식별자(예: C01)
     * @return PDF 본문과 첨부 파일 이름 header
     */
    @Operation(summary = "테스트 증명서 PDF 내려받기", description = "테스트 서버 전용. 내려받은 파일을 바꾸지 않고 사업자등록증명 업로드에 쓴다.")
    @GetMapping("/{certificateId}/file", produces = [MediaType.APPLICATION_PDF_VALUE])
    fun file(
        @PathVariable certificateId: String,
    ): ResponseEntity<ByteArray> {
        val file = fileUseCase.get(certificateId)
        val disposition =
            ContentDisposition
                .attachment()
                .filename(file.fileName)
                .build()
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
            .contentType(MediaType.APPLICATION_PDF)
            .body(file.content)
    }
}
