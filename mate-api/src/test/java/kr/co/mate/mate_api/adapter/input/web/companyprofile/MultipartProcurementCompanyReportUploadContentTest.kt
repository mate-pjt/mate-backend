package kr.co.mate.mate_api.adapter.input.web.companyprofile

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.mock.web.MockMultipartFile
import org.springframework.web.multipart.MultipartFile
import java.io.IOException

class MultipartProcurementCompanyReportUploadContentTest {
    @Test
    fun `multipart metadata와 reopen stream을 application 경계로 전달하되 문자열은 redacted다`() {
        val raw = "SECRET-BUSINESS-ROW".toByteArray()
        val content =
            MultipartProcurementCompanyReportUploadContent(
                MockMultipartFile("file", "secret-report.csv", "text/csv", raw),
            )

        assertThat(content.declaredSizeBytes).isEqualTo(raw.size.toLong())
        assertThat(content.originalFilename).isEqualTo("secret-report.csv")
        assertThat(content.openStream().use { it.readAllBytes() }).isEqualTo(raw)
        assertThat(content.openStream().use { it.readAllBytes() }).isEqualTo(raw)
        assertThat(content.toString()).doesNotContain("secret-report.csv", "SECRET-BUSINESS-ROW")
    }

    @Test
    fun `multipart stream open 실패는 upload adapter에서 숨기지 않는다`() {
        val multipart = mock(MultipartFile::class.java)
        `when`(multipart.size).thenReturn(1)
        `when`(multipart.inputStream).thenThrow(IOException("stream unavailable"))
        val content = MultipartProcurementCompanyReportUploadContent(multipart)

        assertThrows<IOException> { content.openStream() }
    }
}
