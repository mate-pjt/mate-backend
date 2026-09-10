package kr.co.mate.mate_api.application.port.input.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplate
import java.time.OffsetDateTime

/** 템플릿 원본을 관리하는 공개 업무 계약이다. 발송 내용 수정과 독립적이다. */
interface AdminNotificationTemplateUseCase {
    /**
     * 저장 템플릿을 생성 최신순으로 조회한다.
     * @param pagination 검증된 page/size/offset
     * @param activeOnly true이면 비활성 템플릿은 제외한다.
     * @return 목록과 전체 건수. 일치하는 항목이 없으면 content가 비어 있다.
     */
    fun list(
        pagination: AdminNotificationPageQuery,
        activeOnly: Boolean,
    ): AdminNotificationTemplatePageResult

    /**
     * 비활성을 포함해 저장된 원본을 읽는다.
     * @param templateId 양수 템플릿 ID
     * @return 현재 저장 원본과 수정 이력
     * @throws kr.co.mate.mate_api.global.exception.MateException 잘못된 ID는 ADN001, 부재는 ADN002
     */
    fun find(templateId: Long): AdminNotificationTemplateResult

    /**
     * 새 원본을 저장한다.
     * @param command 정규화한 이름/내용과 신뢰한 인증 주체
     * @return revision 1의 생성 결과
     */
    fun create(command: CreateAdminNotificationTemplateCommand): AdminNotificationTemplateResult

    /**
     * 조회한 버전의 원본을 수정한다. 발송에 보존한 문구는 변경하지 않는다.
     * @param command 양수 ID/기대 버전, 정규화된 새 값과 인증 주체
     * @return 동일 필드값이면 시각/버전도 그대로, 변경이면 새 버전의 원본
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력 ADN001, 부재 ADN002, 버전 충돌 ADN004, 비활성 ADN003.
     * 버전은 no-op보다 먼저 검사한다.
     */
    fun update(command: UpdateAdminNotificationTemplateCommand): AdminNotificationTemplateResult

    /**
     * 원본을 비활성화해 새 사용을 막는다. 과거 출처와 단건 조회는 보존한다.
     * @param command 양수 ID/기대 버전과 인증 주체
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력 ADN001, 부재 ADN002, 버전 충돌 ADN004.
     * 이미 비활성이어도 버전 검사를 통과해야 하며 이때 추가 변경은 없다.
     */
    fun disable(command: DisableAdminNotificationTemplateCommand)
}

/** 템플릿 생성에 필요한 정규화 값과 인증 경계의 주체다. */
data class CreateAdminNotificationTemplateCommand(
    val template: AdminNotificationTemplate,
    val actor: AdminNotificationActor,
)

/** 현재 revision을 확인한 원본 수정 요청이다. */
data class UpdateAdminNotificationTemplateCommand(
    val templateId: Long,
    val expectedRevision: Long,
    val template: AdminNotificationTemplate,
    val actor: AdminNotificationActor,
)

/** 조회한 버전의 템플릿을 비활성화하는 요청이다. */
data class DisableAdminNotificationTemplateCommand(
    val templateId: Long,
    val expectedRevision: Long,
    val actor: AdminNotificationActor,
)

/** 원본의 현재 내용과 신뢰한 생성/수정 이력이다. disabledAt null은 활성 상태다. */
data class AdminNotificationTemplateResult(
    val templateId: Long,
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

/** 템플릿 page와 같은 읽기 상태에서 센 전체 건수다. */
data class AdminNotificationTemplatePageResult(
    val content: List<AdminNotificationTemplateResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)
