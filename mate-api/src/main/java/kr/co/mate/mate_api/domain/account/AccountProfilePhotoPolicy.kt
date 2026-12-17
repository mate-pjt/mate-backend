package kr.co.mate.mate_api.domain.account

import kr.co.mate.mate_api.global.exception.AccountProfilePhotoErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.Duration

/** 본인 사진의 업로드 주소를 발급할 때와 파일을 확정할 때 같은 기준을 적용한다. */
object AccountProfilePhotoPolicy {
    val urlDuration: Duration = Duration.ofMinutes(10)

    /**
     * @param contentType 브라우저가 요청하거나 저장소가 확인한 이미지 형식
     * @param sizeBytes 사진 한 장의 바이트 수
     * @throws MateException JPG·PNG 이외의 형식이거나 비어 있거나 5MB를 넘는 사진
     */
    fun requireAcceptable(
        contentType: String?,
        sizeBytes: Long,
    ) {
        if (contentType != "image/jpeg" && contentType != "image/png") throw MateException(AccountProfilePhotoErrorCode.TYPE_NOT_ALLOWED)
        if (sizeBytes > 5L * 1024 * 1024) throw MateException(AccountProfilePhotoErrorCode.TOO_LARGE)
        if (sizeBytes < 1L) throw MateException(AccountProfilePhotoErrorCode.UPLOAD_INVALID)
    }
}
