package kr.co.mate.mate_api.domain.testfixture

import java.security.MessageDigest
import java.time.LocalDate

/**
 * 테스트 서버에서 사업자등록증명 인증 흐름을 시험할 때 올리는 가짜 증명서 한 장이다.
 *
 * 시험하는 사람은 이 증명서의 PDF를 내려받아 그대로 올린다. 서버는 올라온 파일의 SHA-256이
 * 이 PDF와 같으면 문자 판독(OCR) 서비스를 부르지 않고 [ocr]에 정해 둔 결과를 쓴다.
 * 판독 뒤 국세청·나라장터 확인은 [businessNumber]에 해당하는 테스트 회사 시나리오를 따른다.
 *
 * @property certificateId 경로와 파일 이름에 쓰는 짧은 식별자(예: C01)
 * @property title 시험하는 사람이 목록에서 고를 때 보는 시나리오 이름
 * @property expectedResult 이 증명서를 올렸을 때 화면에서 기대하는 결과 설명
 * @property businessNumber 증명서에 적힌 하이픈 없는 10자리 사업자번호
 * @property ocr 문자 판독이 돌려줄 결과
 */
data class TestFixtureCertificate(
    val certificateId: String,
    val title: String,
    val expectedResult: String,
    val businessNumber: String,
    val ocr: TestFixtureCertificateOcr,
) {
    /** 내려받기와 판독 결과 매칭에 함께 쓰는, 바이트가 항상 같은 PDF 파일 내용 */
    val pdf: ByteArray by lazy { TestFixtureCertificatePdf.render(this) }

    /** [pdf]의 소문자 16진수 SHA-256. 업로드된 파일이 이 증명서인지 판단하는 기준이다. */
    val sha256: String by lazy { MessageDigest.getInstance("SHA-256").digest(pdf).joinToString("") { "%02x".format(it) } }

    /** 내려받을 때 쓰는 파일 이름 */
    val fileName: String get() = "mate-test-certificate-$certificateId.pdf"

    init {
        require(certificateId.matches(CERTIFICATE_ID)) { "Test fixture certificate ID must look like C01" }
        require(TestFixtureCompanyCatalog.find(businessNumber) != null) { "Test fixture certificate must use a test company number" }
    }

    private companion object {
        val CERTIFICATE_ID = Regex("^C[0-9]{2}$")
    }
}

/** 가짜 증명서를 문자 판독했을 때 돌려줄 결과다. */
sealed interface TestFixtureCertificateOcr {
    /**
     * 사업자등록증명의 여섯 필수 값을 모두 읽은 성공 결과다.
     *
     * @property representativeName 증명서에 적힌 대표자명. 테스트 회사의 등록 대표자명과 다르면 국세청 진위확인이 불일치가 된다.
     * @property openingDate 증명서에 적힌 개업일
     * @property issueDateOffsetDays 판독한 날(한국 날짜)을 기준으로 한 발급일. 0이면 오늘, -31이면 31일 전, 1이면 내일이다.
     */
    data class Succeeded(
        val companyName: String,
        val representativeName: String,
        val openingDate: LocalDate,
        val businessAddress: String,
        val issueDateOffsetDays: Long,
    ) : TestFixtureCertificateOcr

    /**
     * 문자 판독이 실패한 결과다.
     *
     * @property category 판독 실패 이유. 판독 실패 분류(CompanyDocumentOcrFailureCategory)의 이름과 같다.
     * @property retryable 같은 파일로 자동 재시도할 수 있는 일시 실패인지 여부
     */
    data class Failed(
        val category: String,
        val retryable: Boolean,
    ) : TestFixtureCertificateOcr
}
