package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastOutcomeSaveCommand
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 끝난 개찰에 AI 투찰가를 넣어 본 결과를 저장하고, 넣어 볼 차례인 개찰을 찾는다. */
interface BidForecastOutcomeStorePort {
    /**
     * AI 투찰가를 아직 넣어 보지 않았거나, 넣어 본 뒤에 다시 계산한 개찰을 최근 것부터 찾는다.
     *
     * 자료가 모자라 보여 주지 않는 예측, 투찰 마감이나 그 개찰 뒤의 자료까지 배운 예측, 예측할 때와 예비가격 범위가 달라진 개찰은 빠진다.
     *
     * 찾기 전에 끝난 개찰을 차례에서 빼므로 부르는 쪽의 트랜잭션 안에서만 쓴다.
     *
     * @param limit 최대 회차 수
     * @return 넣어 볼 회차와 AI 투찰가의 사정률. 없으면 빈 목록
     */
    fun findDue(limit: Int): List<DueForecastOutcomeReadModel>

    /**
     * 회차 하나의 결과를 저장한다. 이미 있으면 덮어쓴다.
     *
     * @param command 회차와 결과
     */
    fun save(command: BidForecastOutcomeSaveCommand)
}

/** AI 투찰가를 넣어 볼 개찰 회차다. */
data class DueForecastOutcomeReadModel(
    val bidNoticeId: Long,
    val bidResultId: Long,
    /** 개찰 전 자료로 추천한 사정률(%) */
    val recommendedRate: BigDecimal,
    /** 이 개찰을 계산한 시각. 결과와 함께 저장해 어느 계산에 넣어 본 것인지 남긴다. */
    val analyzedAt: OffsetDateTime,
)
