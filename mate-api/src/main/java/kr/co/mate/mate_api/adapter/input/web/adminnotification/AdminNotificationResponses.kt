package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import java.time.OffsetDateTime

/** 관리자 원본 조회 HTTP 응답이다. 비활성 시각과 확인되지 않은 운영자 ID는 null일 수 있다. */
data class AdminNotificationTemplateResponse(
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

/** 페이지 번호·크기·전체 건수와 응답 항목의 HTTP 모양이다. */
data class AdminNotificationPageResponse<T>(
    val content: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Long,
)

/** 실제 회사 선택에 필요한 최소 HTTP 필드다. */
data class AdminNotificationCompanyResponse(
    val companyId: Long,
    val companyName: String,
    val businessNumber: String,
    val verificationStatus: String,
)

/** 사용자 선택에 필요한 최소 HTTP 필드다. 이름은 null일 수 있다. */
data class AdminNotificationAccountResponse(
    val accountId: Long,
    val name: String?,
    val email: String,
)

/** 선택한 대상의 HTTP 표시다. */
data class AdminNotificationTargetResponse(
    val type: AdminNotificationTargetType,
    val companyId: Long?,
    val accountId: Long?,
)

/** 정규화한 표시 내용, 출처와 조회 시작 시각의 예상 인원이다. 발송 접수 응답이 아니다. */
data class AdminNotificationPreviewResponse(
    val target: AdminNotificationTargetResponse,
    val targetSummary: String,
    val title: String,
    val body: String,
    val actionPath: String?,
    val estimatedCount: Long,
    val checkedAt: OffsetDateTime,
    val sourceTemplateId: Long?,
    val sourceTemplateName: String?,
    val sourceTemplateRevision: Long?,
)
