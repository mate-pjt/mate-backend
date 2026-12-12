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
     * @param uploadId 서버가 발급한 임의의 사진 업로드 번호
     * @return 이미 확정된 번호이면 true. false여도 확정할 때 다른 요청이 먼저 사용할 수 있다.
     */
    fun isProfilePhotoUploadUsed(uploadId: UUID): Boolean

    /**
     * 업로드 번호를 처음 사용하는 경우에만 사진을 교체한다. 번호 사용 기록과 계정 갱신은 함께 반영한다.
     * @param upload 사진을 교체하는 계정과 검증된 업로드 번호
     * @param storageKey 이번 요청이 만든 복사본의 영구 보관 위치
     * @param updatedAt 사진 교체 시각
     * @return 교체 성공, 이미 사용한 번호, 비활성 계정을 구분한다. 예외는 반영 여부를 보장하지 않는다.
     */
    fun replaceProfilePhoto(
        upload: AccountPhotoUpload,
        storageKey: String,
        updatedAt: OffsetDateTime,
    ): AccountPhotoCommitResult

    /** 예상 상태가 일치할 때만 Account 상태를 변경한다. */
    fun updateStatus(
        accountId: Long,
        expected: AccountStatus,
        next: AccountStatus,
        updatedAt: OffsetDateTime,
    ): Boolean
}
