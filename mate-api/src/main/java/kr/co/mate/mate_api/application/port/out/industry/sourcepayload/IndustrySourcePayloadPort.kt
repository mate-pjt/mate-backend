package kr.co.mate.mate_api.application.port.out.industry.sourcepayload

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult

/** 불변 업종 원문과 현재 처리 시도의 연결을 저장한다. 실행 상태는 공통 Job에서 읽는다. */
interface IndustrySourcePayloadPort {
    /**
     * 최초 원문을 저장하고 중복이면 기존 원문을 반환한다.
     * @param command 같은 TX에서 만든 공통 Job 및 원래 수집 근거
     * @return current Job 상태를 포함한 원문. 중복은 최초 fetchedAt을 유지한다.
     */
    fun insertIfAbsent(command: IndustrySourcePayloadInsertCommand): IndustrySourcePayloadResult

    /**
     * 외부 멱등 key의 최초 원문을 찾는다.
     * @param requestKey 외부 접수 식별자
     * @return 원문이 없으면 null
     */
    fun findByRequestKey(requestKey: String): IndustrySourcePayloadResult?

    /**
     * 한 원문과 현재 Job을 조회하며 요청 시 원문만 잠근다.
     * @param id 원문 ID
     * @param forUpdate true이면 호출자는 Job을 먼저 잠근 같은 TX여야 한다.
     * @return 원문이 없으면 null
     */
    fun findById(
        id: Long,
        forUpdate: Boolean = false,
    ): IndustrySourcePayloadResult?

    /**
     * 재처리로 만든 직접 후속 Job만 현재 시도로 바꾼다.
     * @param id 잠근 원문 ID
     * @param expectedJobId 직전 현재 Job ID
     * @param newJobId 같은 TX에서 만든 후속 Job ID
     * @return 비교한 현재 시도가 그대로여서 바뀌었으면 true
     */
    fun changeCurrentJob(
        id: Long,
        expectedJobId: Long,
        newJobId: Long,
    ): Boolean
}
