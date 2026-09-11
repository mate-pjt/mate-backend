package kr.co.mate.mate_api.adapter.out.persistence.adminnotification

import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchReadModel
import kr.co.mate.mate_api.application.port.out.adminnotification.AdminNotificationDispatchSummaryReadModel
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import kr.co.mate.mate_api.generated.jooq.tables.references.ADMIN_NOTIFICATION_DISPATCHES
import org.jooq.Record
import org.jooq.SelectFieldOrAsterisk

/** 저장 열을 목록/상세 모델로 옮긴다. 현재 회사나 템플릿을 조회해 과거 내용을 재구성하지 않는다. */
internal object AdminNotificationDispatchRecordMapper {
    private val table = ADMIN_NOTIFICATION_DISPATCHES
    val summaryFields: List<SelectFieldOrAsterisk> =
        listOf(
            table.ID,
            table.TARGET_TYPE,
            table.COMPANY_ID,
            table.ACCOUNT_ID,
            table.TARGET_SUMMARY,
            table.TITLE,
            table.SOURCE_TEMPLATE_ID,
            table.SOURCE_TEMPLATE_NAME,
            table.SOURCE_TEMPLATE_REVISION,
            table.CREATED_PRINCIPAL,
            table.CREATED_OPERATOR_ID,
            table.CONFIRMED_AT,
            table.COMPLETED_AT,
            table.RECIPIENT_COUNT,
            table.DELIVERED_COUNT,
            table.FAILED_COUNT,
            table.STATUS,
            table.REVISION,
        )

    /**
     * generated field로 읽은 저장 요약을 변환한다.
     * @param row summaryFields를 포함한 DB 행
     * @return 긴 본문과 명단 없는 요약
     * @throws IllegalArgumentException 필수 열이 없거나 저장 상태가 enum과 불일치하는 경우
     */
    internal fun summary(row: Record): AdminNotificationDispatchSummaryReadModel =
        AdminNotificationDispatchSummaryReadModel(
            requireNotNull(row[table.ID]),
            AdminNotificationTarget(
                AdminNotificationTargetType.valueOf(requireNotNull(row[table.TARGET_TYPE])),
                row[table.COMPANY_ID],
                row[table.ACCOUNT_ID],
            ),
            requireNotNull(row[table.TARGET_SUMMARY]),
            requireNotNull(row[table.TITLE]),
            row[table.SOURCE_TEMPLATE_ID],
            row[table.SOURCE_TEMPLATE_NAME],
            row[table.SOURCE_TEMPLATE_REVISION],
            AdminNotificationActor(requireNotNull(row[table.CREATED_PRINCIPAL]), row[table.CREATED_OPERATOR_ID]),
            requireNotNull(row[table.CONFIRMED_AT]),
            row[table.COMPLETED_AT],
            requireNotNull(row[table.RECIPIENT_COUNT]),
            requireNotNull(row[table.DELIVERED_COUNT]),
            requireNotNull(row[table.FAILED_COUNT]),
            AdminNotificationDispatchStatus.valueOf(requireNotNull(row[table.STATUS])),
            requireNotNull(row[table.REVISION]),
        )

    /**
     * 저장 당시 상세를 변환한다.
     * @param row 발송의 전체 저장 열
     * @return 요청 hash를 포함한 내부 상세. hash는 외부 응답에 포함하지 않는다.
     */
    internal fun detail(row: Record): AdminNotificationDispatchReadModel =
        AdminNotificationDispatchReadModel(
            summary(row),
            requireNotNull(row[table.BODY]),
            row[table.ACTION_PATH],
            requireNotNull(row[table.REQUEST_KEY]),
            requireNotNull(row[table.REQUEST_HASH]),
        )
}
