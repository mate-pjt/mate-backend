package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import java.time.OffsetDateTime
import java.util.UUID

/** source 연락과 현재 이의제기 상태를 같은 transaction으로 저장한다. */
fun interface CompanyMergeContactPersistencePort {
    /**
     * 요청 시각은 마이크로초로 절삭하고 실제 선행 사건을 하한으로 보정하여 판정과 저장에 함께 사용한다.
     * 저장된 응답·이의제기 기한은 이동하지 않는다.
     * 새 거절마다 한 번 이의제기할 수 있으며 과거 연락과 요청 key는 보존한다.
     * @param command source 계정과 회사, 현재 revision, 연락 내용 및 멱등 요청 key
     * @return 저장된 현재 revision 또는 쓰기 전 충돌. 과거 key 재시도는 기존 요청만 반환하며 새 이의 상태로 바꾸지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 연락·상태·알림 저장 실패 시 전체 변경을 rollback한다.
     */
    fun submit(command: SubmitCompanyMergeContactPersistenceCommand): CompanyMergeContactPersistenceOutcome
}

data class SubmitCompanyMergeContactPersistenceCommand(
    val actorAccountId: Long,
    val sourceCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val type: CompanyMergeContactType,
    val idempotencyKey: UUID,
    val requestHash: String,
    val message: String,
    val now: OffsetDateTime,
)

sealed interface CompanyMergeContactPersistenceOutcome {
    data class Success(
        val caseId: Long,
        val revision: Long,
    ) : CompanyMergeContactPersistenceOutcome

    data object NotFound : CompanyMergeContactPersistenceOutcome

    data object Forbidden : CompanyMergeContactPersistenceOutcome

    data object RevisionConflict : CompanyMergeContactPersistenceOutcome

    data object StateConflict : CompanyMergeContactPersistenceOutcome

    data object RequestConflict : CompanyMergeContactPersistenceOutcome
}
