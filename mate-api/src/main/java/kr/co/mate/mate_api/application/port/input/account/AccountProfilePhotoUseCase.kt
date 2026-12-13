package kr.co.mate.mate_api.application.port.input.account

import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.global.exception.MateException
import java.util.UUID

/** 로그인한 본인만 개인 프로필 사진을 교체한다. 소속 회사와 직급, 역할은 바뀌지 않는다. */
interface AccountProfilePhotoUseCase {
    /**
     * @param command 본인의 계정 번호와 업로드할 사진의 형식, 바이트 수, SHA-256
     * @return 임시 보관용 업로드 번호와 서명된 PUT 주소, 필수 헤더, 만료 시각
     * @throws MateException 비활성 계정, 잘못된 파일 정보 또는 저장소 오류
     */
    fun createUploadSession(command: CreateAccountProfilePhotoUploadSessionCommand): AccountProfilePhotoUploadSessionResult

    /**
     * @param accountId 로그인한 본인의 계정 번호
     * @param uploadId 본인이 올린 사진의 업로드 번호
     * @return 새 사진을 잠시 표시할 수 있는 주소
     * @throws MateException 계정이 비활성이거나, 사진이 없거나 번호가 만료 또는 이미 처리됐거나, 파일 검증이나 저장에 실패한 경우
     */
    fun replace(
        accountId: Long,
        uploadId: UUID,
    ): AccountProfilePhotoResult
}

/** 서버가 확인한 계정 번호와 사용자가 선택한 사진의 정보다. */
class CreateAccountProfilePhotoUploadSessionCommand(
    val accountId: Long,
    val contentType: String,
    val sizeBytes: Long,
    val sha256: String,
)

/** 파일을 올릴 때 쓸 서명 정보와 확정 요청에 보낼 번호다. */
data class AccountProfilePhotoUploadSessionResult(
    val uploadId: UUID,
    val upload: CompanyDocumentUploadTicket,
)

/** 영구 보관 위치 대신 이번 조회에만 쓸 주소를 전달한다. */
class AccountProfilePhotoResult(
    val profileImageUrl: String,
)
