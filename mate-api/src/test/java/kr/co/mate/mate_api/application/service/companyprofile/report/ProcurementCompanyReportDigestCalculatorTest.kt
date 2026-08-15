package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import kr.co.mate.mate_api.global.config.properties.ProcurementCompanyReportProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class ProcurementCompanyReportDigestCalculatorTest {
    @Test
    fun `declared size가 아니라 zero-read를 포함한 actual bytes로 digest와 limit을 계산한다`() {
        val bytes = "abcdef".toByteArray()
        val source = source(declaredSize = 1, stream = ZeroThenBytesInputStream(bytes))

        val result = ProcurementCompanyReportDigestCalculator(ProcurementCompanyReportProperties(maxFileBytes = 5)).inspect(source)

        assertThat(result.sizeBytes).isEqualTo(6)
        assertThat(result.limitExceeded).isTrue()
        assertThat(result.contentSha256)
            .isEqualTo("bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721")
        assertThat(result.digestPrefix).isEqualTo("bef57ec7f53a")
        assertThat(result.toString()).doesNotContain(result.contentSha256)
    }

    @Test
    fun `declared size가 커도 actual stream이 bound 이하면 초과가 아니다`() {
        val result =
            ProcurementCompanyReportDigestCalculator(ProcurementCompanyReportProperties(maxFileBytes = 3))
                .inspect(source(declaredSize = 10_000, stream = ByteArrayInputStream("abc".toByteArray())))

        assertThat(result.sizeBytes).isEqualTo(3)
        assertThat(result.limitExceeded).isFalse()
    }

    @Test
    fun `stream IOException은 원문 message를 숨긴 typed report failure다`() {
        val marker = "SECRET-BUSINESS-RAW"
        val source =
            source(
                declaredSize = null,
                stream =
                    object : InputStream() {
                        override fun read(): Int = throw IOException(marker)

                        override fun read(
                            bytes: ByteArray,
                            offset: Int,
                            length: Int,
                        ): Int = throw IOException(marker)
                    },
            )

        val error =
            assertThrows<ProcurementCompanyReportParsingException> {
                ProcurementCompanyReportDigestCalculator(ProcurementCompanyReportProperties()).inspect(source)
            }

        assertThat(error.failureCode).isEqualTo("FILE_READ_FAILED")
        assertThat(error.message).doesNotContain(marker)
    }

    private fun source(
        declaredSize: Long?,
        stream: InputStream,
    ) = object : ReopenableProcurementCompanyReportUploadSource {
        override val declaredSizeBytes: Long? = declaredSize
        override val originalFilename: String = "secret-report.csv"

        override fun openStream(): InputStream = stream
    }

    private class ZeroThenBytesInputStream(
        bytes: ByteArray,
    ) : InputStream() {
        private val delegate = ByteArrayInputStream(bytes)
        private var returnedZero = false

        override fun read(): Int = delegate.read()

        override fun read(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (!returnedZero) {
                returnedZero = true
                return 0
            }
            return delegate.read(bytes, offset, length)
        }
    }
}
