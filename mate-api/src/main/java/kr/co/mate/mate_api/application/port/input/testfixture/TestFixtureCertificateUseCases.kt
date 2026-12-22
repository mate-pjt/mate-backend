package kr.co.mate.mate_api.application.port.input.testfixture

/** 테스트 서버에서 사업자등록증명 인증을 시험할 가짜 증명서 목록을 알려 주는 use case다. */
fun interface ListTestFixtureCertificatesUseCase {
    /**
     * 가짜 증명서 시나리오 전체를 식별자 순서로 돌려준다.
     *
     * @return 가짜 증명서 목록. 테스트 회사 기능이 켜진 서버에서는 항상 비어 있지 않다.
     */
    fun list(): List<TestFixtureCertificateResult>
}

/** 가짜 증명서 PDF를 내려주는 use case다. */
fun interface GetTestFixtureCertificateFileUseCase {
    /**
     * 가짜 증명서 PDF를 돌려준다. 같은 증명서면 언제나 같은 바이트라 이 파일을 올리면 서버가 증명서를 알아본다.
     * 없는 식별자면 리소스 없음(RESOURCE_NOT_FOUND) 업무 오류로 실패한다.
     *
     * @param certificateId 목록의 증명서 식별자(예: C01)
     * @return 파일 이름과 PDF 바이트
     */
    fun get(certificateId: String): TestFixtureCertificateFileResult
}

/**
 * 가짜 증명서 한 장의 시나리오 설명과 판독 결과 요약이다.
 *
 * @property businessNumber 증명서에 적힌 하이픈 없는 10자리 사업자번호
 * @property ocrResult 문자 판독 결과. 성공이면 SUCCEEDED, 실패면 판독 실패 분류 이름이다.
 * @property sha256 PDF 파일의 소문자 16진수 SHA-256. 업로드할 때 브라우저가 계산하는 값과 같다.
 */
data class TestFixtureCertificateResult(
    val certificateId: String,
    val title: String,
    val expectedResult: String,
    val businessNumber: String,
    val ocrResult: String,
    val fileName: String,
    val sha256: String,
)

/** 가짜 증명서 PDF 파일이다. */
class TestFixtureCertificateFileResult(
    val fileName: String,
    val content: ByteArray,
)
