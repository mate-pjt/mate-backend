package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 끝난 개찰의 계산 결과를 모아 두고, 계산할 차례인 개찰을 찾는다. */
interface BidOpeningAnalysisStorePort {
    /**
     * 공개된 공고의 개찰 중 계산할 차례인 회차를 최근 개찰부터 찾는다.
     *
     * 아직 계산하지 않은 회차와, 계산한 뒤 나라장터 자료가 바뀐 회차가 대상이다. 공사 A값처럼 개찰 결과 밖에서 늦게 채워지는 값을
     * 기다리는 회차도 다시 고른다.
     *
     * @param retryBefore 계산하지 못한 회차는 이 시각 전에 살펴본 것만 다시 고른다.
     * @param openedAfter 계산하지 못한 회차는 이 시각 뒤에 열린 것만 다시 고른다.
     * @param limit 최대 회차 수
     * @return 계산할 회차. 없으면 빈 목록
     */
    fun findDue(
        retryBefore: OffsetDateTime,
        openedAfter: OffsetDateTime,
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
    /** 지금 저장된 나라장터 자료의 갱신 시각. 계산하는 사이 자료가 바뀌면 이 값으로 다시 고르게 된다. */
    val sourceUpdatedAt: OffsetDateTime,
)
