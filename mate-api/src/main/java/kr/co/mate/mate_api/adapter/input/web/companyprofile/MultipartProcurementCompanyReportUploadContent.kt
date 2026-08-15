package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import org.springframework.web.multipart.MultipartFile
import java.io.InputStream

/** Spring MultipartFile을 reopen 가능한 application upload source로 제한 변환하는 web adapter다. */
class MultipartProcurementCompanyReportUploadContent(
    private val multipartFile: MultipartFile,
) : ReopenableProcurementCompanyReportUploadSource {
    override val declaredSizeBytes: Long = multipartFile.size
    override val originalFilename: String? = multipartFile.originalFilename

    override fun openStream(): InputStream = multipartFile.inputStream

    /** filename이나 multipart 내용을 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "MultipartProcurementCompanyReportUploadContent(declaredSizeBytes=$declaredSizeBytes, content=[REDACTED])"
}
