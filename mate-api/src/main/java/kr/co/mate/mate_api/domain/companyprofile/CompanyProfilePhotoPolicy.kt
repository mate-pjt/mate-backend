package kr.co.mate.mate_api.domain.companyprofile

import kr.co.mate.mate_api.global.exception.CompanyProfilePhotoErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.Duration

/**
 * 회사 프로필 사진으로 받을 수 있는 파일 형식·크기와 사진 URL 수명 규칙이다.
 *
 * 업로드 요청을 받을 때와, 브라우저가 실제로 올린 파일을 확정할 때 같은 규칙으로 두 번 확인한다.
 * 요청에 적은 크기와 실제로 올린 크기가 다를 수 있기 때문이다.
 */
object CompanyProfilePhotoPolicy {
    /** 사진 한 장의 최대 크기(5MB). */
    const val MAX_SIZE_BYTES: Long = 5L * 1024L * 1024L

    /** 브라우저가 사진을 직접 올리는 PUT URL의 수명. */
    val UPLOAD_URL_DURATION: Duration = Duration.ofMinutes(10)

    /** 화면이 사진을 보여 줄 때 쓰는 GET URL의 수명. 조회할 때마다 새로 만든다. */
    val VIEW_URL_DURATION: Duration = Duration.ofMinutes(10)

    private val ALLOWED_CONTENT_TYPES = setOf("image/jpeg", "image/png")

    /**
     * 사진 형식과 크기가 프로필 사진으로 쓸 수 있는지 확인한다.
     *
     * @param contentType 요청에 적었거나 저장소가 돌려준 MIME 형식. 모르면 null이다.
     * @param sizeBytes 파일 크기(byte)
     * @throws MateException JPG·PNG가 아니면 [CompanyProfilePhotoErrorCode.TYPE_NOT_ALLOWED],
     *   5MB를 넘으면 [CompanyProfilePhotoErrorCode.TOO_LARGE], 빈 파일이면 [CompanyProfilePhotoErrorCode.UPLOAD_INVALID]
     */
    fun requireAcceptable(
        contentType: String?,
        sizeBytes: Long,
    ) {
        if (contentType !in ALLOWED_CONTENT_TYPES) throw MateException(CompanyProfilePhotoErrorCode.TYPE_NOT_ALLOWED)
        if (sizeBytes > MAX_SIZE_BYTES) throw MateException(CompanyProfilePhotoErrorCode.TOO_LARGE)
        if (sizeBytes < 1L) throw MateException(CompanyProfilePhotoErrorCode.UPLOAD_INVALID)
    }
}
