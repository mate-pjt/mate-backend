package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationAccountPageResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationAccountResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationCompanyPageResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationCompanyResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationPreviewResult
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationSearchQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationTargetUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.PreviewAdminNotificationQuery
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationSearchKind
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationSearchReadQuery
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTargetQueryPort
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationTemplatePort
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.Locale

/** 하나의 읽기 snapshot에서 검색 page/count 또는 미리보기 원본/대상을 조합한다. 원본·발송을 저장하지 않는다. */
@Service
@Transactional(readOnly = true, timeoutString = "#{@adminNotificationTransactions.timeoutSeconds}", isolation = Isolation.REPEATABLE_READ)
class AdminNotificationTargetQueryService(
    private val transactions: AdminNotificationTransactions,
    private val targets: AdminNotificationTargetQueryPort,
    private val templates: AdminNotificationTemplatePort,
    private val clock: Clock,
) : AdminNotificationTargetUseCase {
    override fun searchCompanies(query: AdminNotificationSearchQuery): AdminNotificationCompanyPageResult {
        val kind =
            if (query.value.length == 10 &&
                query.value.all { it in '0'..'9' }
            ) {
                AdminNotificationSearchKind.BUSINESS_NUMBER
            } else {
                AdminNotificationSearchKind.NAME
            }
        val result = targets.companies(query.readQuery(kind), transactions.budget())
        return AdminNotificationCompanyPageResult(
            result.content.map { AdminNotificationCompanyResult(it.id, it.name, it.businessNumber, it.verificationStatus) },
            query.pagination.page,
            query.pagination.size,
            result.total,
        )
    }

    override fun searchAccounts(query: AdminNotificationSearchQuery): AdminNotificationAccountPageResult {
        val kind = if ('@' in query.value) AdminNotificationSearchKind.EMAIL else AdminNotificationSearchKind.NAME
        val result = targets.accounts(query.readQuery(kind), transactions.budget())
        return AdminNotificationAccountPageResult(
            result.content.map { AdminNotificationAccountResult(it.id, it.name, it.email) },
            query.pagination.page,
            query.pagination.size,
            result.total,
        )
    }

    override fun preview(query: PreviewAdminNotificationQuery): AdminNotificationPreviewResult {
        val budget = transactions.budget()
        val checkedAt = OffsetDateTime.now(clock)
        // 읽기 전용 거래에서 확인한 원본의 출처만 사용하고 입력의 최종 문구는 그대로 보존한다.
        val source =
            query.templateReference?.let { reference ->
                val current =
                    templates.find(reference.templateId, false, budget)
                        ?: throw MateException(AdminNotificationErrorCode.TEMPLATE_NOT_FOUND)
                if (current.revision != reference.expectedRevision) throw MateException(AdminNotificationErrorCode.REVISION_CONFLICT)
                if (current.disabledAt != null) throw MateException(AdminNotificationErrorCode.TEMPLATE_DISABLED)
                current
            }
        // 예상 인원은 현재 조회의 집계이며 명단을 예약하거나 알림을 만들지 않는다.
        val estimate = targets.estimate(query.target, budget) ?: throw MateException(AdminNotificationErrorCode.TARGET_NOT_FOUND)
        return AdminNotificationPreviewResult(
            query.target,
            estimate.summary,
            query.content.title,
            query.content.body,
            query.content.actionPath,
            estimate.count,
            checkedAt,
            source?.id,
            source?.name,
            source?.revision,
        )
    }

    /** 검색 모드가 고른 전체 문자열을 소문자로 맞춘다. locale과 무관하게 동일 입력을 조회한다. */
    private fun AdminNotificationSearchQuery.readQuery(kind: AdminNotificationSearchKind) =
        AdminNotificationSearchReadQuery(kind, value.lowercase(Locale.ROOT), pagination.size, pagination.offset.toInt())
}
