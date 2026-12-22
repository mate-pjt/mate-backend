package kr.co.mate.mate_api.adapter.input.web.testfixture.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureCertificateResult

/** 테스트 서버의 가짜 사업자등록증명 시나리오 한 건을 시험하는 사람에게 보여 주는 응답이다. */
data class TestFixtureCertificateResponse(
    @field:Schema(description = "증명서 식별자. 파일 내려받기 경로에 쓴다.", example = "C01")
    val certificateId: String,
    @field:Schema(description = "시나리오 이름")
    val title: String,
    @field:Schema(description = "이 증명서를 올렸을 때 기대하는 결과")
    val expectedResult: String,
    @field:Schema(description = "증명서에 적힌 사업자번호(하이픈 없는 10자리)", example = "0000000015")
    val businessNumber: String,
    @field:Schema(description = "문자 판독 결과. 성공이면 SUCCEEDED, 실패면 판독 실패 분류 이름", example = "SUCCEEDED")
    val ocrResult: String,
    @field:Schema(description = "내려받는 PDF 파일 이름")
    val fileName: String,
    @field:Schema(description = "PDF 파일의 SHA-256(소문자 16진수). 업로드 요청의 sha256과 같다.")
    val sha256: String,
    @field:Schema(description = "PDF를 내려받는 경로")
    val downloadPath: String,
)

/** use case 결과를 HTTP 응답 모양으로 옮기고 PDF 내려받기 경로를 붙인다. */
fun TestFixtureCertificateResult.toResponse(): TestFixtureCertificateResponse =
    TestFixtureCertificateResponse(
        certificateId = certificateId,
        title = title,
        expectedResult = expectedResult,
        businessNumber = businessNumber,
        ocrResult = ocrResult,
        fileName = fileName,
        sha256 = sha256,
        downloadPath = "/api/v1/test-fixtures/certificates/$certificateId/file",
    )
