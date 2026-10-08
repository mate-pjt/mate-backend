package kr.co.mate.mate_api.application.port.out.industry.sourcepayload

import java.time.OffsetDateTime

/** 항목의 위치와 고정 오류 분류만 저장하며 원문·자유문을 반환하지 않는다. */
interface IndustrySourcePayloadFailurePort {
    /**
     * 잠근 Job의 실패 위치를 중복 없이 보존한다.
     * @param payloadId 원문 ID
     * @param jobId 같은 원문의 처리 시도
     * @param failures 개별 위치·분류. 빈 목록은 실패 없음이다.
     * @param at 주입 Clock의 완료 시각
     */
    fun save(
        payloadId: Long,
        jobId: Long,
        failures: List<IndustrySourcePayloadFailureItem>,
        at: OffsetDateTime,
    )

    /**
     * 같은 raw-job 소속의 오류를 id 오름차순으로 제한 조회한다.
     * @param payloadId 원문 ID
     * @param jobId 조회 시도 ID
     * @param afterFailureId 마지막 본 id. null이면 처음부터 조회한다.
     * @param limit 서비스가 검증한 최대 201행(다음 페이지 확인 포함)
     * @return 해당 범위의 실패 위치. empty면 남은 실패가 없다.
     */
    fun find(
        payloadId: Long,
        jobId: Long,
        afterFailureId: Long?,
        limit: Int,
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
