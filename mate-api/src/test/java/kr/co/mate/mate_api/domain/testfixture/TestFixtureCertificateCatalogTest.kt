package kr.co.mate.mate_api.domain.testfixture

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.security.MessageDigest

class TestFixtureCertificateCatalogTest {
    @Test
    fun `증명서 PDF는 만들 때마다 바이트가 같고 증명서마다 해시가 다르다`() {
        val certificates = TestFixtureCertificateCatalog.certificates

        certificates.forEach { assertThat(TestFixtureCertificatePdf.render(it)).isEqualTo(it.pdf) }
        assertThat(certificates.map { it.sha256 }).doesNotHaveDuplicates().allMatch { it.matches(Regex("^[0-9a-f]{64}$")) }
        assertThat(certificates.map { it.certificateId }).doesNotHaveDuplicates()
    }

    @Test
    fun `해시는 PDF 바이트의 SHA-256이고 대문자로 찾아도 같은 증명서를 돌려준다`() {
        val certificate = TestFixtureCertificateCatalog.certificates.first()
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.pdf).joinToString("") { "%02x".format(it) }

        assertThat(certificate.sha256).isEqualTo(digest)
        assertThat(TestFixtureCertificateCatalog.findBySha256(digest.uppercase())).isSameAs(certificate)
        assertThat(TestFixtureCertificateCatalog.findBySha256("0".repeat(64))).isNull()
    }

    @Test
    fun `PDF는 PDF 머리말과 끝 표시를 갖고 증명서 식별자와 번호를 적는다`() {
        val text = String(TestFixtureCertificateCatalog.findById("C01")!!.pdf, Charsets.US_ASCII)

        assertThat(text).startsWith("%PDF-1.4").endsWith("%%EOF\n").contains("Certificate ID: C01", "Business number: 000-00-00015")
    }

    @Test
    fun `판독 실패 분류는 모두 판독 경계가 아는 이름이다`() {
        val failed = TestFixtureCertificateCatalog.certificates.map { it.ocr }.filterIsInstance<TestFixtureCertificateOcr.Failed>()

        assertThat(failed).isNotEmpty()
        failed.forEach { assertThat(CompanyDocumentOcrFailureCategory.valueOf(it.category).name).isEqualTo(it.category) }
    }

    @Test
    fun `진위 일치 시나리오는 테스트 회사의 등록 대표자명과 개업일을 적고 불일치 시나리오만 다르게 적는다`() {
        val matching = TestFixtureCertificateCatalog.findById("C01")!!
        val mismatch = TestFixtureCertificateCatalog.findById("C07")!!
        val company = TestFixtureCompanyCatalog.find(matching.businessNumber)!!

        val matchingOcr = matching.ocr as TestFixtureCertificateOcr.Succeeded
        assertThat(matchingOcr.representativeName).isEqualTo(company.representativeName)
        assertThat(matchingOcr.openingDate).isEqualTo(company.openingDate)
        assertThat((mismatch.ocr as TestFixtureCertificateOcr.Succeeded).representativeName).isNotEqualTo(company.representativeName)
    }
}
