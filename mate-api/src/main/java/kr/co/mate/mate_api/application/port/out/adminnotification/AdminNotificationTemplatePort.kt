package kr.co.mate.mate_api.application.port.out.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplate
import java.time.OffsetDateTime

/** 정규화한 템플릿 원본을 짧은 application 거래에서 조회·저장한다. */
interface AdminNotificationTemplatePort {
    /**
     * 같은 거래에서 원본을 조회한다.
     * @param id 양수 원본 ID
     * @param lock true이면 수정/비활성화/새 확정과 직렬화할 행 잠금을 확보한다. 읽기 미리보기는 false다.
     * @param budget 현재 거래의 남은 실행 예산
     * @return 비활성을 포함한 원본. 저장행 부재는 null
     */
    fun find(
        id: Long,
        lock: Boolean,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTemplateReadModel?

    /**
     * 생성 최신순 page를 조회한다.
     * @param activeOnly 비활성 제외 여부
     * @param size 최대 50건
     * @param offset 음수가 아닌 Long page offset. 검색 전용 상한을 원본 목록에 추가하지 않는다.
     * @param budget 같은 거래의 실행 예산
     * @return 저장행 목록. 없으면 빈 목록
     */
    fun list(
        activeOnly: Boolean,
        size: Int,
        offset: Long,
        budget: AdminNotificationDbBudget,
    ): List<AdminNotificationTemplateReadModel>

    /**
     * 원본 page의 전체 건수를 센다.
     * @param activeOnly 비활성 제외 여부
     * @param budget 같은 거래의 실행 예산
     * @return 필터에 맞는 총원. 없으면 0
     */
    fun count(
        activeOnly: Boolean,
        budget: AdminNotificationDbBudget,
    ): Long

    /**
     * 새 원본을 저장한다.
     * @param command 정규화 값·주체·생성 기준시각
     * @param budget 거래 예산
     * @return DB가 저장한 revision 1의 원본
     */
    fun insert(
        command: SaveAdminNotificationTemplateCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTemplateReadModel

    /**
     * 잠근 원본의 필드와 버전을 갱신한다.
     * @param id 같은 거래에서 잠근 원본 ID
     * @param command 새 값·주체·변경 기준시각
     * @param budget 거래 예산
     * @return 버전이 증가한 원본
     */
    fun update(
        id: Long,
        command: SaveAdminNotificationTemplateCommand,
        budget: AdminNotificationDbBudget,
    ): AdminNotificationTemplateReadModel

    /**
     * 잠근 원본의 비활성 시각과 버전을 저장한다.
     * @param id 같은 거래에서 잠근 원본 ID
     * @param now 잠금 뒤 얻은 변경 기준시각
     * @param actor 신뢰한 변경 주체
     * @param budget 거래 예산
     */
    fun disable(
        id: Long,
        now: OffsetDateTime,
        actor: AdminNotificationActor,
        budget: AdminNotificationDbBudget,
    )
}

/** 저장 adapter에 넘기는 정규화 문구와 변경 이력이다. */
data class SaveAdminNotificationTemplateCommand(
    val template: AdminNotificationTemplate,
    val actor: AdminNotificationActor,
    val now: OffsetDateTime,
)

/** DB의 템플릿 원본과 감사 열을 application에 전달한다. nullable operator는 미확인 운영자다. */
data class AdminNotificationTemplateReadModel(
    val id: Long,
    val name: String,
    val title: String,
    val body: String,
    val actionPath: String?,
    val revision: Long,
    val disabledAt: OffsetDateTime?,
    val createdPrincipal: String,
    val createdOperatorId: Long?,
    val updatedPrincipal: String,
    val updatedOperatorId: Long?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)
