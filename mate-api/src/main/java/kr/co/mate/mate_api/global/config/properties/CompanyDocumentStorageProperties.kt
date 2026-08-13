package kr.co.mate.mate_api.global.config.properties

import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUploadPolicy
import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** S3 호환 회사 문서 저장소의 업로드 서명·검증 호출에 적용하는 환경별 설정이다. */
@ConfigurationProperties("mate.company-document.storage")
class CompanyDocumentStorageProperties(
    val endpoint: URI? = null,
    val ocrEndpoint: URI? = endpoint,
    val region: String = "ap-northeast-2",
    val bucket: String,
    val pathStyleAccess: Boolean = false,
    val presignDuration: Duration = CompanyDocumentUploadPolicy.PRESIGN_DURATION,
    val ocrPresignDuration: Duration = CompanyDocumentUploadPolicy.OCR_DOWNLOAD_DURATION,
    val sessionDuration: Duration = CompanyDocumentUploadPolicy.SESSION_DURATION,
    val apiCallTimeout: Duration = Duration.ofSeconds(5),
    val apiCallAttemptTimeout: Duration = Duration.ofSeconds(3),
    val versioningRequired: Boolean = true,
    val sseRequired: Boolean = true,
    val accessKey: String? = null,
    val secretKey: String? = null,
) {
    init {
        require(region.isNotBlank()) { "회사 문서 저장소 region이 필요합니다." }
        require(bucket.isNotBlank()) { "회사 문서 저장소 bucket이 필요합니다." }
        require(presignDuration.compareTo(CompanyDocumentUploadPolicy.PRESIGN_DURATION) == 0) {
            "회사 문서 PUT 서명 만료는 10분이어야 합니다."
        }
        require(ocrPresignDuration.compareTo(CompanyDocumentUploadPolicy.OCR_DOWNLOAD_DURATION) == 0) {
            "회사 문서 OCR GET 서명 만료는 2분이어야 합니다."
        }
        require(sessionDuration.compareTo(CompanyDocumentUploadPolicy.SESSION_DURATION) == 0) {
            "회사 문서 upload session 만료는 30분이어야 합니다."
        }
        require(!apiCallTimeout.isZero && !apiCallTimeout.isNegative) { "회사 문서 저장소 호출 timeout은 양수여야 합니다." }
        require(!apiCallAttemptTimeout.isZero && !apiCallAttemptTimeout.isNegative) {
            "회사 문서 저장소 시도 timeout은 양수여야 합니다."
        }
        require(apiCallAttemptTimeout <= apiCallTimeout) { "저장소 시도 timeout은 전체 호출 timeout 이하여야 합니다." }
        require(versioningRequired) { "회사 문서 bucket versioning은 필수입니다." }
        require(
            (accessKey == null && secretKey == null) ||
                (!accessKey.isNullOrBlank() && !secretKey.isNullOrBlank()),
        ) { "회사 문서 저장소 credential은 비어 있지 않은 두 값을 함께 설정해야 합니다." }
    }

    /** credential과 endpoint를 포함할 수 있는 설정값을 문자열 출력에 노출하지 않는다. */
    override fun toString(): String =
        "CompanyDocumentStorageProperties(region=$region, pathStyleAccess=$pathStyleAccess, " +
            "presignDuration=$presignDuration, ocrPresignDuration=$ocrPresignDuration, sessionDuration=$sessionDuration, " +
            "versioningRequired=$versioningRequired, sseRequired=$sseRequired, secrets=[REDACTED])"
}
