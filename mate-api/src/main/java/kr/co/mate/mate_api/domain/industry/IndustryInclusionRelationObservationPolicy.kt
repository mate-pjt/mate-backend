package kr.co.mate.mate_api.domain.industry

import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/** 제한→허용 쌍의 관측 시각과 표시 이름으로 현재 채택할 근거를 판단한다. */
object IndustryInclusionRelationObservationPolicy {
    /** 같은 쌍에 대한 원문 근거. 수집 시각이 최신성 기준이며 처리 시각은 사용하지 않는다. */
    data class Observation(
        val payloadId: Long,
        val fetchedAt: OffsetDateTime,
        val includedName: String,
    )

    /** 새 관측 행의 활성 여부와 기존 활성 행 교체 여부다. */
    enum class Decision { INSERT_ACTIVE, REPLACE_ACTIVE, INSERT_INACTIVE }

    /**
     * 최신 관측을 채택하되 과거 관측도 이력으로 보존할 수 있게 저장 결정을 돌려준다.
     * 같은 시각의 이름 충돌은 원천 모순이다. 의미가 같을 때만 높은 원문 ID로 동률을 정한다.
     * 이름이 같아도 최신 관측을 기록해야 뒤늦은 중간 시각의 입력이 현재 값을 덮어쓰지 않는다.
     *
     * @param incoming 저장할 새 원문의 관측
     * @param active 현재 채택한 관측. null이면 활성 근거가 없다.
     * @param history 이 쌍의 모든 기존 관측. empty는 처음 관측된 쌍이다.
     * @return 신규 활성, 기존 활성 교체, 또는 처음부터 비활성 이력으로 보존할 결정
     * @throws MateException 동일 시각의 이름이 상충하거나 삭제 이력만 있어 삭제 시각의 최신성을 입증할 수 없을 때
     */
    fun decide(
        incoming: Observation,
        active: Observation?,
        history: List<Observation>,
    ): Decision {
        if (active == null && history.isNotEmpty()) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "업종 관계의 삭제 근거가 불명확해 자동 복원할 수 없습니다.")
        }
        if (history.any { it.fetchedAt.isEqual(incoming.fetchedAt) && it.includedName != incoming.includedName }) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "같은 수집 시각의 업종 관계 이름이 충돌합니다.")
        }
        if (active == null) return Decision.INSERT_ACTIVE
        return if (incoming.fetchedAt.isAfter(active.fetchedAt) ||
            (incoming.fetchedAt.isEqual(active.fetchedAt) && incoming.payloadId > active.payloadId)
        ) {
            Decision.REPLACE_ACTIVE
        } else {
            Decision.INSERT_INACTIVE
        }
    }
}
