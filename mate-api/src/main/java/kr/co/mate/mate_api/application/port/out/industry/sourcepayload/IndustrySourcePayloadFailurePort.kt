package kr.co.mate.mate_api.application.port.out.industry.sourcepayload

import java.time.OffsetDateTime

/** 항목의 위치와 고정 오류 분류만 저장하며 원문·자유문을 반환하지 않는다. */
interface IndustrySourcePayloadFailurePort {
    /**
     * worker 실패와 최종 검산 실패를 분리해 불변 이력으로 보존한다.
     * 최종 검산은 선택된 terminal Job만 허용하며 같은 TX에서 일치하는 회차 검산을 저장해야 한다.
     * @param payloadId 원문 ID
     * @param jobId 같은 원문의 처리 시도
     * @param failures 개별 위치·분류. 빈 목록은 실패 없음이다.
     * @param at 주입 Clock의 완료 시각
     * @param validationRevision null은 PROCESSING worker 실패, 비음수 값은 새 v3 최종 검산 번호다.
     * 저장된 검산 번호 재사용·귀속/상태 모순·이력 변경은 저장 오류로 거절해 호출자 TX를 되돌린다.
     */
    fun save(
        payloadId: Long,
        jobId: Long,
        failures: List<IndustrySourcePayloadFailureItem>,
        at: OffsetDateTime,
        validationRevision: Long? = null,
    )

    /**
     * 같은 raw-job 소속의 오류를 id 오름차순으로 제한 조회한다.
     * @param payloadId 원문 ID
     * @param jobId 조회 시도 ID
     * @param afterFailureId 마지막 본 id. null이면 처음부터 조회한다.
     * @param limit 서비스가 검증한 최대 201행(다음 페이지 확인 포함)
     * @param validationRevision null이면 worker 실패만, 값이 있으면 그 최종 검산 번호만 읽는다.
     * @return 해당 범위의 실패 위치. empty면 남은 실패가 없다.
     */
    fun find(
        payloadId: Long,
        jobId: Long,
        afterFailureId: Long?,
        limit: Int,
        validationRevision: Long? = null,
    ): List<IndustrySourcePayloadFailureItem>
}

/** 그룹 위치는 1-based, 항목 위치는 0-based이며 null group은 관계 문자열 전체 오류다. */
data class IndustrySourcePayloadFailureItem(
    val itemIndex: Int,
    val groupIndex: Int?,
    val scope: String,
    val errorCode: String,
    val errorField: String?,
    val failureId: Long = 0,
)
