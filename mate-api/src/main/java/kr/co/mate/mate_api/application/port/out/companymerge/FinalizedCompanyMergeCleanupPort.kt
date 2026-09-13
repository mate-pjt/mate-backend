package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupFailure
import java.time.OffsetDateTime

/** 과거 성공 건을 한정 탐색하고 회사·사건 잠금 뒤 새 성공 정리 작업을 등록한다. */
interface FinalizedCompanyMergeCleanupDiscoveryPort {
    /**
     * @param limit 한 번에 검사할 최대 후보 수로 1~1000이다
     * @param now Clock이 제공하는 등록 기준 시각
     * @return 새로 등록한 작업 수. 후보가 없거나 다른 탐색기가 먼저 등록했으면 0. 한 후보 실패는 다음 후보를 막지 않는다
     * @throws IllegalArgumentException limit가 허용 범위를 벗어나면 탐색 전에 거절한다
     */
    fun discoverBatch(
        limit: Int,
        now: OffsetDateTime,
    ): Int
}

/** 성공 결과를 바꾸지 않고 문서 예약과 완료 뒤 회사 소유 자료 삭제를 수행한다. */
interface FinalizedCompanyMergeCleanupPort {
    /**
     * @param command 작업자와 시작 시각, 최소 1마이크로초 뒤의 lease 종료 시각
     * @return 성공 정리 전용 작업의 소유권으로 lease는 DB와 같은 마이크로초로 절삭한다. 실행할 후보가 없으면 null
     * @throws IllegalArgumentException lease 기간이 1마이크로초 미만이면 거절한다
     */
    fun claimNext(command: ClaimCompanyMergeCleanupCommand): CompanyMergeCleanupClaim?

    /**
     * @param claim 성공 정리 테이블에서 얻은 현재 작업 소유권
     * @param now 문서 예약 기준 시각. 선행 저장 시각을 반영한 시각도 lease 종료보다 빨라야 한다
     * @return 준비 완료, 보호 보류 또는 lease 상실. 보류 시 새 삭제 예약과 원본 자료 변경은 없다
     * @throws RuntimeException DB 실패는 전체 준비를 rollback하며 별도 retry transaction으로 복구한다
     */
    fun prepare(
        claim: CompanyMergeCleanupClaim,
        now: OffsetDateTime,
    ): FinalizedCompanyMergeCleanupResult

    /**
     * @param claim 성공 정리 테이블에서 얻은 현재 작업 소유권
     * @param now 완료 기준 시각. 실제 문서 완료와 소유 자료 선행 시각도 하한으로 사용한다
     * @return 문서와 DB 정리 완료, 대기·보호 보류 또는 lease 상실. 사건·계정·소속 이력은 보존한다
     * @throws RuntimeException DB 삭제와 작업 완료 중 실패하면 같은 transaction 전체를 rollback한다
     */
    fun complete(
        claim: CompanyMergeCleanupClaim,
        now: OffsetDateTime,
    ): FinalizedCompanyMergeCleanupResult

    /**
     * @param command 현재 작업자·시도와 실패 및 다음 실행 시각으로 최소 1마이크로초인 대기 기간을 마이크로초로 절삭해 보존한다
     * @param failure 문서 내용이나 저장소 key를 포함하지 않는 실패 분류
     * @return 현재 lease 안에서 재시도를 저장하면 true, 만료되거나 오래된 소유권이면 false
     * @throws IllegalArgumentException 대기 기간이 1마이크로초 미만이면 거절한다
     */
    fun markRetry(
        command: RetryCompanyMergeCleanupCommand,
        failure: FinalizedCompanyMergeCleanupFailure,
    ): Boolean
}

/** 성공 정리 한 단계의 관찰 결과이며 준비와 완료를 구별하여 예약만으로 완료하지 않는다. */
sealed interface FinalizedCompanyMergeCleanupResult {
    data object Prepared : FinalizedCompanyMergeCleanupResult

    data object Completed : FinalizedCompanyMergeCleanupResult

    data object LostLease : FinalizedCompanyMergeCleanupResult

    /** 원본 전체 작업을 보류한 이유다. */
    data class Deferred(
        val reason: FinalizedCompanyMergeCleanupFailure,
    ) : FinalizedCompanyMergeCleanupResult
}
