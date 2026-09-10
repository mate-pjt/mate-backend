package kr.co.mate.mate_api.adapter.input.web.adminnotification

import tools.jackson.databind.annotation.JsonDeserialize
import java.util.UUID

/** 최종 표시 문구와 선택 대상을 함께 접수하는 JSON이다. requestKey는 UUID 문자열이다. */
data class ConfirmAdminNotificationRequest(
    @param:JsonDeserialize(using = AdminNotificationUuidDeserializer::class)
    val requestKey: UUID,
    val target: AdminNotificationTargetRequest,
    val content: AdminNotificationContentRequest,
    val templateReference: AdminNotificationTemplateReferenceRequest? = null,
)

/** 재처리 접수 JSON이다. 기대 버전은 null/누락을 허용하지 않는 정수다. */
data class RetryAdminNotificationRequest(
    @param:JsonDeserialize(using = AdminNotificationUuidDeserializer::class)
    val requestKey: UUID,
    @param:JsonDeserialize(using = AdminNotificationRequiredLongDeserializer::class)
    val expectedRevision: Long,
)
