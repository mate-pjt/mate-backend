package kr.co.mate.mate_api.application.port.out.account

import kr.co.mate.mate_api.application.port.out.account.command.AccountInsertCommand
import kr.co.mate.mate_api.application.port.out.account.result.AccountAuthenticationStateRecord
import kr.co.mate.mate_api.application.port.out.account.result.AccountPhotoCommitResult
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import java.time.OffsetDateTime
import java.util.UUID

interface AccountPort {
    /** 신규 Account를 저장한다. */
    fun insert(command: AccountInsertCommand): AccountRecord

    /** soft-delete되지 않은 Account 전체 저장 모델을 ID로 조회한다. */
    fun findById(accountId: Long): AccountRecord?

    /** access 검증에 필요한 Account 상태 최소 컬럼만 ID로 조회한다. */
    fun findAuthenticationStateById(accountId: Long): AccountAuthenticationStateRecord?

    /** Account 상태 변경 transaction을 위해 전체 저장 모델을 잠금 조회한다. */
    fun findByIdForUpdate(accountId: Long): AccountRecord?

    /**
     * 확정 대기 번호를 저장하며 만료된 번호는 정리한다.
     * @param uploadId 서버가 새로 발급한 사진 업로드 번호
     * @param expiresAt 브라우저에 전달한 업로드 주소의 만료 시각
     */
    fun registerProfilePhotoUpload(
        uploadId: UUID,
        expiresAt: OffsetDateTime,
    )

    /**
     * @param uploadId 본인 사진으로 사용할 업로드 번호
     * @return 아직 만료되지 않은 대기 번호이면 true. 실제 파일 소유자는 계정별 저장소 경로로 별도 확인한다.
     */
    fun isProfilePhotoUploadPending(uploadId: UUID): Boolean

    /**
     * 계정 잠금을 얻은 뒤 대기 번호의 만료를 재확인한다. 대기 번호 삭제와 사진 변경은 함께 반영한다.
     * @param upload 사진을 교체하는 계정과 검증된 업로드 번호
     * @param storageKey 이번 요청이 만든 복사본의 영구 보관 위치
     * @return 교체 성공, 유효하지 않은 번호, 비활성 계정을 구분한다. 예외는 반영 여부를 보장하지 않는다.
     */
    fun replaceProfilePhoto(
        upload: AccountPhotoUpload,
        storageKey: String,
    ): AccountPhotoCommitResult

    /**
     * 계정 상태 변경과 개인 자료 저장을 직렬화하되 외래 키 검사는 허용한다.
     *
     * @param accountId 잠글 계정
     * @return 활성 계정을 잠갔으면 참
     */
    fun lockActiveAccount(accountId: Long): Boolean

    /** 예상 상태가 일치할 때만 Account 상태를 변경한다. */
    fun updateStatus(
        accountId: Long,
        expected: AccountStatus,
        next: AccountStatus,
        updatedAt: OffsetDateTime,
    ): Boolean
}
