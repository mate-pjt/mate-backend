package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime

/** 기한이 도달한 합치기 사건 하나의 검토 개시 또는 정리를 원자적으로 처리한다. */
fun interface CompanyMergeExpiryPersistencePort {
    /**
     * @param now 응답·보호·이의제기 마감을 평가할 서버 기준 시각
     * @return 하나의 검토 개시 또는 정리를 저장하면 true, 후보가 없거나 잠금 후 대상이 아니면 false
     * @throws IllegalStateException 기한 전이나 알림 저장을 원자적으로 완료하지 못하면 rollback한다.
     */
    fun expireNext(now: OffsetDateTime): Boolean
}
