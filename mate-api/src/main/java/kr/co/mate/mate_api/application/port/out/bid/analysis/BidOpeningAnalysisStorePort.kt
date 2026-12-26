package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 끝난 개찰의 계산 결과를 모아 두고, 계산할 차례인 개찰을 찾는다. */
interface BidOpeningAnalysisStorePort {
    /**
     * 계산해 둔 회차 중 이제 보여 줄 수 없는 것을, 참여 업체가 아직 없는 회차로 되돌린다.
     *
     * 재입찰 일정이 나오면 결과까지 받은 회차가 다시 미공개로 바뀌기도 하고, 공고나 회차가 지워지기도 한다. 행은 지우지 않아 이
     * 회차에 딸린 AI 투찰가 채점이 남고, 결과가 다시 공개되면 [findDue]가 그 회차를 다시 고른다.
     *
     * @param now 이 시각까지 열린 개찰만 그대로 둔다.
     * @param changedSince 개찰 결과가 이때부터 바뀐 회차만 확인한다. 공고만 지워진 회차는 null을 넣어 모두 확인할 때 비운다.
     */
    fun clearWithdrawn(
        now: OffsetDateTime,
        changedSince: OffsetDateTime?,
    )

    /**
     * 공개된 공고의 개찰 중 계산할 차례인 회차를 최근 개찰부터 찾는다.
     *
     * 아직 계산하지 않은 회차와, 계산한 뒤 나라장터 자료가 바뀐 회차가 대상이다. 개찰 결과뿐 아니라 공고의 낙찰하한율, 공사 A값,
     * 기초금액처럼 계산에 쓰는 자료가 하나라도 바뀌면 다시 고른다. 재입찰 때문에 미리 만들어 둔 회차는 결과가 나온 뒤에 고른다.
     *
     * @param now 이 시각까지 열린 개찰만 찾는다.
     * @param changedSince 개찰 결과가 이때부터 바뀐 회차만 찾는다. null이면 모두 찾는데, 지난 자료를 다 읽으므로 드물게만 쓴다.
     * @param retryResultIds 개찰 결과가 [changedSince]보다 먼저 바뀌었어도 함께 찾을 회차
     * @param limit 최대 회차 수
     * @return 계산할 회차. 없으면 빈 목록
     */
    fun findDue(
        now: OffsetDateTime,
        changedSince: OffsetDateTime?,
        retryResultIds: Set<Long>,
        limit: Int,
    ): List<DueBidOpeningReadModel>

    /**
     * 회차 하나의 계산 결과를 저장한다. 이미 있으면 덮어쓴다.
     *
     * @param command 회차와 계산 결과
     */
    fun save(command: BidOpeningAnalysisSaveCommand)
}

/** 계산할 차례인 개찰 회차다. */
data class DueBidOpeningReadModel(
    val bidNoticeId: Long,
    val bidResultId: Long,
    val bidType: BidType,
    /** 수요기관 이름. 없으면 공고기관 이름이다. */
    val agencyName: String,
    val openedAt: OffsetDateTime,
    /** 한 시도의 업체만 참가할 수 있는 공고의 시도 이름. 여러 시도거나 제한이 없으면 null이다. */
    val regionName: String?,
    /** 계산에 쓰는 나라장터 자료가 마지막으로 바뀐 시각 */
    val sourceUpdatedAt: OffsetDateTime,
    /** 계산에 쓰는 나라장터 자료의 버전. 계산하는 사이 자료가 바뀌면 이 값이 달라져 다시 고르게 된다. */
    val sourceVersion: BigDecimal,
)
