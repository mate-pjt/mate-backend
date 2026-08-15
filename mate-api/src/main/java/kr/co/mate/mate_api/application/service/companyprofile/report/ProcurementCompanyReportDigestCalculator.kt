package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import kr.co.mate.mate_api.global.config.properties.ProcurementCompanyReportProperties
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.springframework.stereotype.Component
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

/** 실제 upload stream을 끝까지 읽어 byte count와 SHA-256을 계산한다. */
@Component
class ProcurementCompanyReportDigestCalculator(
    private val properties: ProcurementCompanyReportProperties,
) {
    /** declared size와 무관하게 실제 byte 수를 세고 application limit 초과 여부를 반환한다. */
    fun inspect(source: ReopenableProcurementCompanyReportUploadSource): ProcurementCompanyReportDigestInspection {
        val digest = MessageDigest.getInstance("SHA-256")
        var sizeBytes = 0L
        try {
            source.openStream().use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    digest.update(buffer, 0, read)
                    sizeBytes += read
                }
            }
        } catch (exception: IOException) {
            throw ProcurementCompanyReportParsingException(
                ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT,
                "FILE_READ_FAILED",
                "보고서 stream을 읽을 수 없습니다.",
            )
        }
        return ProcurementCompanyReportDigestInspection(
            contentSha256 = digest.digest().joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) },
            sizeBytes = sizeBytes,
            limitExceeded = sizeBytes > properties.maxFileBytes,
        )
    }

    private companion object {
        const val BUFFER_SIZE = 32 * 1024
    }
}

/** digest 계산 결과이며 전체 digest는 문자열 출력에서 숨긴다. */
data class ProcurementCompanyReportDigestInspection(
    val contentSha256: String,
    val sizeBytes: Long,
    val limitExceeded: Boolean,
) {
    val digestPrefix: String
        get() = contentSha256.take(DIGEST_PREFIX_LENGTH)

    override fun toString(): String =
        "ProcurementCompanyReportDigestInspection(sizeBytes=$sizeBytes, limitExceeded=$limitExceeded, digest=[REDACTED])"

    private companion object {
        const val DIGEST_PREFIX_LENGTH = 12
    }
}
