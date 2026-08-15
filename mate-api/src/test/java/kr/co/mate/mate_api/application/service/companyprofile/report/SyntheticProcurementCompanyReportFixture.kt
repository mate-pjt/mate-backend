package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

internal object SyntheticProcurementCompanyReportFixture {
    fun resourceText(): String =
        requireNotNull(javaClass.getResource("/fixtures/companyprofile/report/ui-adoaaa-010r-synthetic.tsv.txt"))
            .readText(StandardCharsets.UTF_8)

    fun source(
        text: String = resourceText(),
        charset: Charset = StandardCharsets.UTF_16LE,
        includeBom: Boolean = true,
        originalFilename: String = "UI-ADOAAA-010R.synthetic.csv",
    ): ReopenableProcurementCompanyReportUploadSource {
        val encoded = text.toByteArray(charset)
        val bom =
            when (charset) {
                StandardCharsets.UTF_16LE -> byteArrayOf(0xFF.toByte(), 0xFE.toByte())
                StandardCharsets.UTF_16BE -> byteArrayOf(0xFE.toByte(), 0xFF.toByte())
                else -> byteArrayOf()
            }
        val bytes = if (includeBom) bom + encoded else encoded
        return ByteArrayUploadSource(bytes, originalFilename)
    }

    fun rawSource(
        bytes: ByteArray,
        originalFilename: String = "UI-ADOAAA-010R.synthetic.csv",
    ): ReopenableProcurementCompanyReportUploadSource = ByteArrayUploadSource(bytes, originalFilename)

    private class ByteArrayUploadSource(
        private val bytes: ByteArray,
        override val originalFilename: String,
    ) : ReopenableProcurementCompanyReportUploadSource {
        override val declaredSizeBytes: Long = bytes.size.toLong()

        override fun openStream(): InputStream = ByteArrayInputStream(bytes)

        override fun toString(): String = "ByteArrayUploadSource(size=${bytes.size}, content=[REDACTED])"
    }
}
