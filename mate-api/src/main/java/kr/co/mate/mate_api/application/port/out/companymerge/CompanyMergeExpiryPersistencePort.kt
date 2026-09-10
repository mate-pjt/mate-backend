package kr.co.mate.mate_api.application.port.out.companymerge

import java.time.OffsetDateTime

/** 기한이 도달한 합치기 사건 하나의 검토 개시 또는 정리를 원자적으로 처리한다. */
fun interface CompanyMergeExpiryPersistencePort {
    /**
     * 후보 조회 시 요청 시각을 마이크로초로 절삭하고 잠금 후 실제 선행 사건을 반영하여 기존 마감을 재평가한다.
     * @param now 응답·보호·이의제기 마감을 평가할 서버 요청 시각. 저장된 기한 자체는 이동하지 않는다
     * @return 하나의 검토 개시 또는 정리를 저장하면 true, 후보가 없거나 잠금 후 대상이 아니면 false
     * @throws IllegalStateException 기한 전이나 알림 저장을 원자적으로 완료하지 못하면 rollback한다.
     */
    fun expireNext(now: OffsetDateTime): Boolean
}
