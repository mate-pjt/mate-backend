package kr.co.mate.mate_api.application.port.input.biddeadlinereminder

import kr.co.mate.mate_api.domain.biddeadlinereminder.BidDeadlineReminderUnit
import java.time.OffsetDateTime

/** 내부 인증이 확인한 변경 주체. 실제 관리자 계정이 없는 인증에서는 operatorId를 만들지 않는다. */
data class BidDeadlineReminderActor(
    val principal: String,
    val operatorId: Long?,
)

/** 새 공통 간격과 인증된 변경 주체다. value는 검증 전 입력이며 저장 결과는 Int32다. */
data class CreateBidDeadlineReminderRuleCommand(
    val value: Long,
    val unit: BidDeadlineReminderUnit,
    val actor: BidDeadlineReminderActor,
)

/** 같은 자원 ID를 유지하며 간격을 바꾸는 요청이다. expectedRevision은 마지막으로 읽은 버전이다. */
data class UpdateBidDeadlineReminderRuleCommand(
    val ruleId: Long,
    val value: Long,
    val unit: BidDeadlineReminderUnit,
    val expectedRevision: Long,
    val actor: BidDeadlineReminderActor,
)

/** 과거 이력을 남기고 규칙을 비활성화하는 요청이다. */
data class DeleteBidDeadlineReminderRuleCommand(
    val ruleId: Long,
    val expectedRevision: Long,
    val actor: BidDeadlineReminderActor,
)

/** 관리자에게 반환할 저장된 규칙이다. value와 offsetMinutes는 양의 Int32이고 effectiveFrom은 현재 간격의 적용 시작이다. */
data class BidDeadlineReminderRuleResult(
    val id: Long,
    val value: Int,
    val unit: BidDeadlineReminderUnit,
    val offsetMinutes: Int,
    val effectiveFrom: OffsetDateTime,
    val revision: Long,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

/** 서비스 공통 마감 간격의 조회·변경 계약이다. HTTP 인증은 입력 adapter가 수행한다. */
interface BidDeadlineReminderRuleUseCase {
    /**
     * 활성 규칙을 조회한다.
     * @return 환산 분 내림차순, ID 오름차순의 규칙. 모두 삭제했다면 빈 목록이며 기본값을 되살리지 않는다.
     */
    fun list(): List<BidDeadlineReminderRuleResult>

    /**
     * 지금부터 적용할 간격을 추가한다. 이미 지난 예정 알림을 소급하지 않도록 적용 시작을 저장한다.
     * @param command 표시 간격과 인증된 주체. principal은 공백이 아닌 255자 이하이고 operatorId는 null 또는 양수다.
     * @return revision 1인 저장된 규칙
     * @throws kr.co.mate.mate_api.global.exception.MateException 잘못된 간격은 BDR001, 같은 활성 간격은 BDR003, 잘못된 주체는 C001
     */
    fun create(command: CreateBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleResult

    /**
     * 현재 버전의 규칙을 수정한다. 동일 표시 저장도 먼저 버전을 확인하며, 일치하면 시각과 버전을 보존한다.
     * 환산 분이 같고 표시만 바뀌면 적용 시작을 보존한다. 실제 간격 변경만 새 적용 시작을 갖는다.
     * 이는 표시를 고친 것만으로 받을 수 있던 알림이 사라지지 않게 하기 위함이다.
     * @param command 양수 규칙 ID·기대 버전, 새 간격과 인증된 주체
     * @return 저장된 규칙. 동일 표시의 재저장은 기존 결과를 반환한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 없음·삭제는 BDR002, 버전 불일치는 BDR004, 간격 오류는 BDR001, 활성 중복은 BDR003, 일반 입력 오류는 C001
     */
    fun update(command: UpdateBidDeadlineReminderRuleCommand): BidDeadlineReminderRuleResult

    /**
     * 규칙을 삭제 표시하고 과거 전달 이력을 유지한다.
     * @param command 양수 규칙 ID·기대 버전과 인증된 주체
     * @throws kr.co.mate.mate_api.global.exception.MateException 없는 ID는 BDR002, 활성 행의 버전 불일치는 BDR004, 일반 입력 오류는 C001.
     * 이미 삭제된 행은 기대 버전과 관계없이 성공해 같은 삭제 요청을 재시도할 수 있다.
     */
    fun delete(command: DeleteBidDeadlineReminderRuleCommand)
}
