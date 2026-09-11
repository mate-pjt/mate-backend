package kr.co.mate.mate_api.adapter.input.web.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import tools.jackson.databind.annotation.JsonDeserialize

/** 템플릿 생성 JSON이다. 문구는 원문 문자열로 binding하고 업무 정규화는 application 입력에 변환할 때 수행한다. */
data class CreateAdminNotificationTemplateRequest(
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val name: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val title: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val body: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val actionPath: String? = null,
)

/** 템플릿 수정 JSON이다. expectedRevision은 필수 JSON 정수다. */
data class UpdateAdminNotificationTemplateRequest(
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val name: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val title: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val body: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val actionPath: String? = null,
    @param:JsonDeserialize(using = AdminNotificationRequiredLongDeserializer::class)
    val expectedRevision: Long,
)

/** 직접 작성과 템플릿 참조 모두에 필수인 이번 표시 문구 JSON이다. */
data class AdminNotificationContentRequest(
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val title: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val body: String,
    @param:JsonDeserialize(using = AdminNotificationStringDeserializer::class)
    val actionPath: String? = null,
)

/** 선택 방식과 해당 ID의 JSON 모양이다. 입력한 정수는 문자열/소수 변환 없이 전달한다. */
data class AdminNotificationTargetRequest(
    @param:JsonDeserialize(using = AdminNotificationTargetTypeDeserializer::class)
    val type: AdminNotificationTargetType,
    @param:JsonDeserialize(using = AdminNotificationNullableLongDeserializer::class)
    val companyId: Long? = null,
    @param:JsonDeserialize(using = AdminNotificationNullableLongDeserializer::class)
    val accountId: Long? = null,
)

/** 불러온 출처를 표현하는 JSON이다. 두 필드가 모두 없으면 직접 작성이다. */
data class AdminNotificationTemplateReferenceRequest(
    @param:JsonDeserialize(using = AdminNotificationNullableLongDeserializer::class)
    val templateId: Long? = null,
    @param:JsonDeserialize(using = AdminNotificationNullableLongDeserializer::class)
    val expectedRevision: Long? = null,
)

/** 대상과 최종 문구가 필수인 미리보기 JSON이다. */
data class PreviewAdminNotificationRequest(
    val target: AdminNotificationTargetRequest,
    val content: AdminNotificationContentRequest,
    val templateReference: AdminNotificationTemplateReferenceRequest? = null,
)
