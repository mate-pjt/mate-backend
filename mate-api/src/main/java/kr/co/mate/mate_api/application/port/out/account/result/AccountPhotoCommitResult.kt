package kr.co.mate.mate_api.application.port.out.account.result

/** 사진 교체 결과다. 확정 대기 번호가 유효하지 않거나 계정이 비활성이면 이번 요청의 사진은 계정에 저장되지 않았다. */
enum class AccountPhotoCommitResult {
    APPLIED,
    INVALID_UPLOAD,
    INACTIVE,
}
