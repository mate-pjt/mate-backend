package kr.co.mate.mate_api.application.port.out.biddeadlinereminder

import kr.co.mate.mate_api.application.port.input.biddeadlinereminder.BidDeadlineReminderActor
import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderInterval
import java.time.OffsetDateTime

/** 저장된 규칙의 내부 조회값이다. deletedAt이 있으면 과거 참조만 유지하는 규칙이다. */
data class BidDeadlineReminderRuleReadModel(
    val id: Long,
    val interval: BidDeadlineReminderInterval,
    val effectiveFrom: OffsetDateTime,
    val revision: Long,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
    val deletedAt: OffsetDateTime?,
)

/** 규칙을 저장할 값이다. 시각은 application의 Clock에서 확정하며 operatorId는 실제로 확인한 경우에만 사용한다. */
data class SaveBidDeadlineReminderRuleCommand(
    val interval: BidDeadlineReminderInterval,
    val effectiveFrom: OffsetDateTime,
    val now: OffsetDateTime,
    val actor: BidDeadlineReminderActor,
)

/** 규칙의 잠금과 저장 경계다. 잠금·수정은 호출자의 같은 transaction 안에서 수행한다. */
interface BidDeadlineReminderRulePort {
    /**
     * 활성 규칙을 읽는다.
     * @return 환산 분 내림차순, ID 오름차순의 목록. 활성 규칙이 없으면 빈 목록
     */
    fun findActive(): List<BidDeadlineReminderRuleReadModel>

    /**
     * 삭제 행도 포함해 현재 규칙을 잠근다.
     * @param ruleId 변경하려는 규칙의 양수 ID
     * @return 잠금 후 최신 값 또는 한 번도 존재하지 않은 ID이면 null
     */
    fun lockById(ruleId: Long): BidDeadlineReminderRuleReadModel?

    /**
     * 신규 규칙을 저장한다.
     * @param command 검증된 간격, 적용 시작·생성 시각과 인증된 주체
     * @return DB가 확정한 식별자·시각과 revision 1의 규칙
     * @throws kr.co.mate.mate_api.global.exception.MateException 동일 활성 환산 간격이면 BDR003. 다른 DB 실패는 숨기지 않는다.
     */
    fun insert(command: SaveBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleReadModel

    /**
     * 잠근 활성 규칙의 간격을 변경하고 버전을 하나 올린다.
     * @param ruleId 같은 transaction에서 잠그고 버전을 확인한 규칙 ID
     * @param command 새 표시·적용 시작·변경 시각과 주체
     * @return DB에 저장된 최신 규칙
     * @throws kr.co.mate.mate_api.global.exception.MateException 동일 활성 환산 간격이면 BDR003. 다른 DB 실패는 숨기지 않는다.
     */
    fun update(
        ruleId: Long,
        command: SaveBidDeadlineReminderRuleCommand,
    ): BidDeadlineReminderRuleReadModel

    /**
     * 잠근 활성 규칙을 삭제 표시하고 버전을 하나 올린다.
     * @param ruleId 같은 transaction에서 잠그고 버전을 확인한 규칙 ID
     * @param now 잠금 후 확정한 삭제 시각
     * @param actor 인증이 확인한 변경 주체
     * @throws IllegalStateException 잠근 활성 행 한 건을 변경하지 못하면 저장 계약 위반으로 실패한다.
     */
    fun softDelete(
        ruleId: Long,
        now: OffsetDateTime,
        actor: BidDeadlineReminderActor,
    )
}
