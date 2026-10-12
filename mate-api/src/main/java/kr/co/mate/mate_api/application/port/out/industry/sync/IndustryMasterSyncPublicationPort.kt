package kr.co.mate.mate_api.application.port.out.industry.sync

import kr.co.mate.mate_api.domain.industry.IndustryActiveRelation
import kr.co.mate.mate_api.domain.industry.IndustryRelationObservation
import kr.co.mate.mate_api.domain.industry.IndustryRelationSetChange
import java.time.OffsetDateTime

/** 전체 검증 관측과 현재 관계 이력의 대조 및 차이 반영만 담당한다. 원문 처리/공통 Job을 실행하지 않는다. */
interface IndustryMasterSyncPublicationPort {
    /**
     * 관측 source와 모든 기존 활성 source를 코드순으로 조회하고 관계 이력을 읽는다.
     * @param observations 한 회차의 검증된 관측. empty도 기존 전체 관계와 대조한다.
     * @param baseline 등록 당시 전체·부분 게시 회차. null이면 입증된 이전 삭제 회차가 없다.
     * @param lock true이면 V59/run/Job/raw를 잠근 호출자 TX에서 source→관계 순으로 잠근다.
     * false는 TX 밖 준비 조회이며 게시 직전 다시 확인해야 한다.
     * @return 현재 활성 행, 없는/삭제된 source, 현재 baseline의 전체·부분 게시 선행 이력으로 입증되지 않은 deleted-only 쌍
     */
    fun inspect(
        observations: List<IndustryRelationObservation>,
        baseline: Long?,
        lock: Boolean,
    ): IndustryMasterSyncPublicationState

    /**
     * 잠근 상태에서 검증된 차이를 보존 이력으로 반영한다. 기존 행의 의미·원문 FK를 덮어쓰지 않는다.
     * @param runId 이번 완료 회차
     * @param state 같은 TX에서 잠금 조회한 관계와 source
     * @param change 순수 집합 정책의 차이. blocked는 호출할 수 없다.
     * @param at Clock이 공급한 실제 반영 시각
     * @throws kr.co.mate.mate_api.global.exception.MateException 변경 행수/대상 불일치는 I014이며 전체 TX를 되돌린다.
     */
    fun apply(
        runId: Long,
        state: IndustryMasterSyncPublicationState,
        change: IndustryRelationSetChange,
        at: OffsetDateTime,
    )
}

/** 준비와 잠근 재검산이 같은 대상을 보았는지 비교하는 값. source ID도 보존해 code 재사용을 감지한다. */
data class IndustryMasterSyncPublicationState(
    val sourceIds: Map<String, Long>,
    val active: List<IndustryActiveRelation>,
    val unavailableSources: Set<String>,
    val unverifiedDeletedPairs: Set<Pair<String, String>>,
)
