package kr.co.mate.mate_api.application.port.out.matchedbidemail

import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import java.time.Duration
import java.time.Instant

/**
 * 회차의 변경되지 않는 후보 집합과 계정 작업 생성 위치를 보관한다.
 * 모든 조회·저장은 DB 한도 초과나 저장소 사용 불가 시 호출 실패로 전달하며 빈 결과로 위장하지 않는다.
 */
interface MatchedBidEmailCampaignPort {
    /**
     * @param window 복구 시에도 바꾸지 않을 발송 회차
     * @param limits 공개 잠금 밖의 짧은 조회에 적용할 DB 한도
     * @return 저장된 회차. 아직 생성하지 않았으면 null
     */
    fun find(
        window: MatchedBidEmailWindow,
        limits: MatchedBidEmailDatabaseLimits,
    ): MatchedBidEmailCampaign?

    /**
     * @param limits 공개 잠금 밖의 짧은 계정 상한 조회에 적용할 DB 한도
     * @return 지금 관찰한 가장 큰 계정 ID. 계정이 없으면 0이며 공개 테이블 잠금 밖에서 읽는다.
     */
    fun accountUpperBound(limits: MatchedBidEmailDatabaseLimits): Long

    /**
     * 공개 기록 작성과 후보 복사의 순서를 보호한다. 호출자의 짧은 저장 작업 종료까지 보호가 이어진다.
     * @param limits 현재 저장 작업에만 적용할 DB 대기·실행 한도
     * 한도 안에 보호를 얻지 못하면 전체 저장 작업을 실패시켜 후보 일부가 남지 않게 한다.
     */
    fun lockPublications(limits: MatchedBidEmailDatabaseLimits)

    /**
     * 번호별 첫 공개가 구간에 속하는 공고를 고정한다. 예전 번호의 정정은 신규가 아니므로 제외한다.
     * 대표는 구간 끝 전에 공개된 차수 안에서만 고른다. 복구 때 뒤늦은 정정을 오늘 카드로 끌어오지 않는다.
     * 차수는 숫자로 비교한다. 선행 0이 다른 동등 차수는 기존 비교처럼 원문 게시시각, 내부 ID 순으로 결정한다.
     * 원문 게시시각이 없으면 동등 차수의 후순위로 두며, 숫자로 확인할 수 없는 차수는 최신이라고 추측하지 않고 제외한다.
     * @param command 잠금 밖에서 읽은 계정 상한과 잠금 뒤 확인한 작성 시각, 회차
     * @return 동시에 먼저 저장한 회차가 있으면 그 회차를 반환하며 상한·후보를 덮어쓰지 않는다.
     * 호출자는 공개 기록 보호를 먼저 얻어야 하며 저장 실패 시 회차와 후보를 함께 취소한다.
     */
    fun create(command: CreateMatchedBidEmailCampaignCommand): MatchedBidEmailCampaign

    /**
     * @param campaignId 계정 작업을 생성할 회차 ID
     * @param limits 현재 저장 작업에만 적용할 DB 한도
     * @return 생성 위치를 독점 확인한 회차. 회차가 없으면 null
     * 잠금 대기나 저장소 오류는 호출 실패로 전달한다.
     */
    fun lockForEnumeration(
        campaignId: Long,
        limits: MatchedBidEmailDatabaseLimits,
    ): MatchedBidEmailCampaign?

    /**
     * @param campaign 잠금으로 확인한 마지막 영구 작업 생성 위치와 최초 계정 상한
     * @param limit 한 번에 영구 작업을 만들 최대 계정 수, 양수
     * @return 현재 ON·ACTIVE·미삭제인 계정 ID 오름차순. 빈 목록이면 남은 대상이 없다.
     */
    fun eligibleAccounts(
        campaign: MatchedBidEmailCampaign,
        limit: Int,
    ): List<Long>

    /**
     * 추천 성공 여부와 무관하게 복구할 PENDING 작업을 먼저 영구 생성하고 같은 저장 작업에서 cursor를 옮긴다.
     * @param command 잠근 회차에서 순서대로 읽은 계정들과 읽기 완료 여부, 작성 시각
     * 한 계정 저장이라도 실패하면 작업 묶음과 cursor 모두 취소해야 한다. 기존 계정 작업은 덮어쓰지 않는다.
     */
    fun createPendingAndAdvance(command: EnumerateMatchedBidEmailAccountsCommand)

    /**
     * @param campaignId 한 번 고정한 후보를 읽을 회차 ID
     * @param afterId 직전 묶음의 마지막 공고 ID, 첫 조회는 0
     * @param limit 한 번에 읽을 양수 공고 수
     * @return ID 오름차순의 다음 후보. 빈 목록이면 끝이며 호출자는 끝까지 읽기 전 추천 완료로 저장하지 않는다.
     */
    fun candidateIds(
        campaignId: Long,
        afterId: Long,
        limit: Int,
    ): Set<Long>
}

/** cursor는 추천 성공 위치가 아니라 PENDING 작업이 영구 생성된 위치다. completed여도 준비 중 작업이 남을 수 있다. */
data class MatchedBidEmailCampaign(
    val id: Long,
    val window: MatchedBidEmailWindow,
    val accountUpperBound: Long,
    val accountCursor: Long,
    val enumerationCompleted: Boolean,
)

/** 새 회차 작성 입력. 계정 상한은 공개 잠금을 얻기 전에 한 번 읽어 전달한다. */
data class CreateMatchedBidEmailCampaignCommand(
    val window: MatchedBidEmailWindow,
    val accountUpperBound: Long,
    val preparedAt: Instant,
)

/** 한 묶음의 계정 작업과 생성 위치를 함께 기록하는 입력이다. */
data class EnumerateMatchedBidEmailAccountsCommand(
    val campaign: MatchedBidEmailCampaign,
    val accountIds: List<Long>,
    val enumerationCompleted: Boolean,
    val now: Instant,
)

/** 호출자가 공급하는 DB 기술 한도. 설정 binding과 무관하며 밀리초 이상인 양수만 허용한다. */
data class MatchedBidEmailDatabaseLimits(
    val statementTimeout: Duration,
    val lockTimeout: Duration,
) {
    init {
        require(lockTimeout.toMillis() > 0 && statementTimeout >= lockTimeout) { "DB 실행·잠금 한도가 올바르지 않습니다." }
    }
}
