package kr.co.mate.mate_api.domain.companymerge

import java.time.OffsetDateTime

/** 성공 기록은 보존하고 현재 사용하지 않는 미인증 원본만 정리한다. 인증 회사의 이후 상태는 원본 정리 조건이 아니다. */
class FinalizedCompanyMergeCleanupPolicy {
    /**
     * 성공한 서로 다른 회사 사이의 사건이며 원본 사용이 종료되었는지 판단한다.
     * @param type 저장된 사건 유형
     * @param status 저장된 사건 상태
     * @param sourceCompanyId 삭제하려는 원본 회사
     * @param targetCompanyId 성공 당시 자료를 받은 회사
     * @param sourceDeleted 원본 사용 종료 시각이 존재하면 true
     * @return 등록 가능한 성공 사건이면 true, 미완료·동일 회사·미종료 원본이면 false
     */
    fun canRegister(
        type: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        sourceCompanyId: Long,
        targetCompanyId: Long,
        sourceDeleted: Boolean,
    ): Boolean =
        type == CompanyMergeCaseType.CROSS_COMPANY &&
            status == CompanyMergeCaseStatus.FINALIZED &&
            sourceCompanyId != targetCompanyId &&
            sourceDeleted

    /**
     * 현재 보호할 사용 흔적이 있으면 전체 원본 정리를 보류한다. 한 문서만 제외한 부분 완료도 허용하지 않는다.
     * @param eligible 등록 조건이 아직 유지되며 원본 인증 상태도 UNVERIFIED이면 true
     * @param activeMembership 활성 원본 소속이 있으면 true
     * @param protectedIdentity 현재 사업자 identity가 원본을 연결하면 true
     * @param otherCleanup 다른 삭제 사건 또는 문서 정리 소유자가 있으면 true
     * @param protectedDocument 원본 version이나 저장소 위치를 다른 회사 자료가 참조하면 true
     * @param purgeInFlight 보호 자료에 이미 발행된 문서 삭제 claim이 있으면 true
     * @return 보류 사유. null이면 현재 확인한 보호 조건으로는 정리를 차단하지 않는다
     */
    fun blockingReason(
        eligible: Boolean,
        activeMembership: Boolean,
        protectedIdentity: Boolean,
        otherCleanup: Boolean,
        protectedDocument: Boolean,
        purgeInFlight: Boolean,
    ): FinalizedCompanyMergeCleanupFailure? =
        when {
            !eligible -> FinalizedCompanyMergeCleanupFailure.INELIGIBLE_SOURCE
            activeMembership -> FinalizedCompanyMergeCleanupFailure.ACTIVE_MEMBERSHIP
            protectedIdentity -> FinalizedCompanyMergeCleanupFailure.PROTECTED_IDENTITY
            otherCleanup -> FinalizedCompanyMergeCleanupFailure.OTHER_CLEANUP
            protectedDocument && purgeInFlight -> FinalizedCompanyMergeCleanupFailure.PURGE_ALREADY_IN_FLIGHT
            protectedDocument -> FinalizedCompanyMergeCleanupFailure.PROTECTED_DOCUMENT
            else -> null
        }

    /**
     * 보호 보류는 충분히 기다려 정상 작업 처리 기회를 주고, 일시 실패와 문서 대기는 기존 단계별 backoff를 따른다.
     * @param failure 현재 자료 삭제를 보류한 안전한 사유
     * @param attemptCount 지금 실패한 작업 시도 번호로 1 이상
     * @param failedAt Clock 실패 시각이며 저장 계층이 선행 시각 하한을 추가 적용한다
     * @return 보호 조건이면 한 시간 뒤, 일시 실패·대기이면 기존 retry 정책으로 정한 미래 시각
     * @throws IllegalArgumentException attemptCount가 1 미만이면 거절한다
     */
    fun nextAttemptAt(
        failure: FinalizedCompanyMergeCleanupFailure,
        attemptCount: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime {
        require(attemptCount >= 1)
        return when (failure) {
            FinalizedCompanyMergeCleanupFailure.DOCUMENT_LOCK_BUSY,
            FinalizedCompanyMergeCleanupFailure.DOCUMENTS_PENDING,
            FinalizedCompanyMergeCleanupFailure.PERSISTENCE_FAILURE,
            ->
                CompanyMergeCleanupRetryPolicy().nextAttemptAt(
                    attemptCount,
                    failedAt,
                )
            else -> failedAt.plusHours(1)
        }
    }
}

/** 실패 내용·문서 key 없이 durable retry에 보관할 안전한 사유다. */
enum class FinalizedCompanyMergeCleanupFailure {
    INELIGIBLE_SOURCE,
    ACTIVE_MEMBERSHIP,
    PROTECTED_IDENTITY,
    OTHER_CLEANUP,
    PROTECTED_DOCUMENT,
    PURGE_ALREADY_IN_FLIGHT,
    DOCUMENT_LOCK_BUSY,
    DOCUMENTS_PENDING,
    PERSISTENCE_FAILURE,
}
