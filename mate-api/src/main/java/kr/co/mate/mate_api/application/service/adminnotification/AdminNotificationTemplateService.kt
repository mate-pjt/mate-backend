package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplatePageResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTemplateUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.CreateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.DisableAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.UpdateAdminNotificationTemplateCommand
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTemplatePort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTemplateReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.SaveAdminNotificationTemplateCommand
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

/** 원본 변경의 검증·행 잠금·Clock 시각을 조합한다. SQL과 HTTP 직렬화는 소유하지 않는다. */
@Service
@Transactional(readOnly = true, timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}", isolation = Isolation.REPEATABLE_READ)
class AdminNotificationTemplateService(
    private val transactions: AdminNotificationTransactions,
    private val templates: AdminNotificationTemplatePort,
    private val clock: Clock,
) : AdminNotificationTemplateUseCase {
    override fun list(
        pagination: AdminNotificationPageQuery,
        activeOnly: Boolean,
    ): AdminNotificationTemplatePageResult {
        val budget = transactions.budget()
        val rows = templates.list(activeOnly, pagination.size, pagination.offset, budget)
        return AdminNotificationTemplatePageResult(
            rows.map { it.result() },
            pagination.page,
            pagination.size,
            templates.count(activeOnly, budget),
        )
    }

    override fun find(templateId: Long): AdminNotificationTemplateResult {
        validIds(templateId)
        return (templates.find(templateId, false, transactions.budget()) ?: missing()).result()
    }

    @Transactional(timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}")
    override fun create(command: CreateAdminNotificationTemplateCommand): AdminNotificationTemplateResult =
        templates
            .insert(
                SaveAdminNotificationTemplateCommand(command.template, command.actor, OffsetDateTime.now(clock)),
                transactions.budget(),
            ).result()

    @Transactional(timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}")
    override fun update(command: UpdateAdminNotificationTemplateCommand): AdminNotificationTemplateResult {
        validIds(command.templateId, command.expectedRevision)
        val budget = transactions.budget()
        val current = templates.find(command.templateId, true, budget) ?: missing()
        // 현재 버전을 먼저 확인해 동일 내용이라는 이유로 오래된 요청을 승인하지 않는다.
        revision(current, command.expectedRevision)
        if (current.disabledAt != null) throw MateException(AdminNotificationErrorCode.TEMPLATE_DISABLED)
        val value = command.template
        if (current.name == value.name &&
            current.title == value.content.title &&
            current.body == value.content.body &&
            current.actionPath == value.content.actionPath
        ) {
            return current.result()
        }
        // 잠금 대기 이후 시각을 기록해 갱신 시각이 앞선 변경보다 역행하지 않게 한다.
        return templates
            .update(
                current.id,
                SaveAdminNotificationTemplateCommand(value, command.actor, OffsetDateTime.now(clock)),
                budget,
            ).result()
    }

    @Transactional(timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}")
    override fun disable(command: DisableAdminNotificationTemplateCommand) {
        validIds(command.templateId, command.expectedRevision)
        val budget = transactions.budget()
        val current = templates.find(command.templateId, true, budget) ?: missing()
        // 이미 비활성인 경우에도 기대 버전 검사 후에만 추가 변경 없이 종료한다.
        revision(current, command.expectedRevision)
        if (current.disabledAt != null) return
        templates.disable(current.id, OffsetDateTime.now(clock), command.actor, budget)
    }

    /** HTTP 외 호출도 양수 ID/버전 계약을 지키게 한다. revision 생략은 단건 조회에만 사용한다. */
    private fun validIds(
        id: Long,
        revision: Long = 1,
    ) {
        if (id <= 0 || revision <= 0) throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
    }

    /** 잠근 행의 버전이 다르면 변경을 시작하기 전에 호출자에게 충돌을 알린다. */
    private fun revision(
        current: AdminNotificationTemplateReadModel,
        expected: Long,
    ) {
        if (current.revision != expected) throw MateException(AdminNotificationErrorCode.REVISION_CONFLICT)
    }

    private fun missing(): Nothing = throw MateException(AdminNotificationErrorCode.TEMPLATE_NOT_FOUND)

    private fun AdminNotificationTemplateReadModel.result() =
        AdminNotificationTemplateResult(
            id,
            name,
            title,
            body,
            actionPath,
            revision,
            disabledAt,
            createdPrincipal,
            createdOperatorId,
            updatedPrincipal,
            updatedOperatorId,
            createdAt,
            updatedAt,
        )
}
