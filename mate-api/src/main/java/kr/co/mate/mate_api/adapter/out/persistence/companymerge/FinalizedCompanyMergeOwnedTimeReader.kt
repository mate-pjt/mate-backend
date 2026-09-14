package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_INDUSTRY_REPRESENTATIVE_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_CHANGE_REQUEST_COMMANDS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_HANDOFFS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_REPORT_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.UNVERIFIED_COMPANY_REGISTRATION_REQUESTS
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record1
import org.jooq.Select
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 기존 회사 자료 삭제 목록과 같은 소유 범위에서 실제 발생 시각의 하한을 읽는다. */
@Component
internal class FinalizedCompanyMergeOwnedTimeReader(
    private val dsl: DSLContext,
) {
    /**
     * 회사 및 비동기 메일 기록 잠금을 보유한 transaction에서 삭제할 자료의 마지막 발생 시각을 구한다.
     * @param sourceCompanyId 회사 행을 잠근 삭제 대상 원본으로 target 및 외부 수집 원문은 포함하지 않는다
     * @return 삭제 목록의 실제 생성·변경·관찰·처리 시각 중 가장 늦은 DB 마이크로초 시각. 자료가 없으면 null
     * 미래 실행 예정인 expires_at과 업무 기준일은 제외하며, valid_to는 이력 종료가 실제 저장된 시각이라 포함한다.
     */
    fun latestOccurredAt(sourceCompanyId: Long): OffsetDateTime? {
        val capabilityIds =
            dsl
                .select(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID)
                .from(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
                .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(sourceCompanyId))
        val certificationIds =
            dsl
                .select(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID)
                .from(COMPANY_PUBLIC_CERTIFICATION_VALUES)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(sourceCompanyId))
        val requestIds =
            dsl
                .select(COMPANY_MEMBERSHIP_REQUESTS.ID)
                .from(COMPANY_MEMBERSHIP_REQUESTS)
                .where(COMPANY_MEMBERSHIP_REQUESTS.COMPANY_ID.eq(sourceCompanyId))
        val invitationIds =
            dsl
                .select(COMPANY_MEMBERSHIP_INVITATIONS.ID)
                .from(COMPANY_MEMBERSHIP_INVITATIONS)
                .where(COMPANY_MEMBERSHIP_INVITATIONS.COMPANY_ID.eq(sourceCompanyId))
        // CompanyMergeOwnedDataPurger의 26개 목록과 함께 유지한다. 시간 컬럼이 없는 change_request_permissions는 부모 시각으로 보호한다.
        // 부모 회사 updated_at만으로는 child 변경 시각을 알 수 없어 모든 상태의 실제 소유 자료를 한 SQL에서 집계한다.
        val sources =
            listOf(
                with(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES) {
                    latestRows(this, COMPANY_ID.eq(sourceCompanyId), CONFIRMED_AT, DEACTIVATED_AT, CREATED_AT, UPDATED_AT)
                },
                with(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), VALID_FROM, VALID_TO, CREATED_AT) },
                with(
                    COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES,
                ) { latestRows(this, CAPABILITY_ENTRY_ID.`in`(capabilityIds), OBSERVED_AT, CREATED_AT) },
                with(
                    COMPANY_INDUSTRIES,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), CREATED_AT, UPDATED_AT, DELETED_AT, CONFIRMED_AT) },
                with(COMPANY_INDUSTRY_HISTORY) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), VALID_FROM, VALID_TO, CREATED_AT) },
                with(
                    COMPANY_INDUSTRY_PROJECTION_STATES,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), OBSERVED_AT, CREATED_AT, UPDATED_AT) },
                with(COMPANY_INDUSTRY_PROVENANCES) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), OBSERVED_AT, CREATED_AT) },
                with(
                    COMPANY_INDUSTRY_REPRESENTATIVE_HISTORY,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), VALID_FROM, VALID_TO, CREATED_AT) },
                with(
                    COMPANY_INDUSTRY_REPRESENTATIVE_PROVENANCES,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), OBSERVED_AT, CREATED_AT) },
                with(
                    COMPANY_INDUSTRY_REPRESENTATIVE_STATES,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), CONFIRMED_AT, CREATED_AT, UPDATED_AT) },
                with(COMPANY_MEMBERSHIP_CHANGE_REQUESTS) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), CREATED_AT, PROCESSED_AT) },
                with(COMPANY_MEMBERSHIP_CHANGE_REQUEST_COMMANDS) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), PROCESSED_AT) },
                with(COMPANY_MEMBERSHIP_INVITATIONS) {
                    latestRows(
                        this,
                        COMPANY_ID.eq(sourceCompanyId),
                        CANCELED_AT,
                        DECLINED_AT,
                        ACCEPTED_AT,
                        CREATED_AT,
                        UPDATED_AT,
                        COMPLETED_AT,
                    )
                },
                with(
                    COMPANY_MEMBERSHIP_INVITATION_HANDOFFS,
                ) { latestRows(this, INVITATION_ID.`in`(invitationIds), CONSUMED_AT, CREATED_AT) },
                with(COMPANY_MEMBERSHIP_INVITATION_MAIL_DELIVERIES) {
                    latestRows(this, INVITATION_ID.`in`(invitationIds), REQUESTED_AT, CLAIMED_AT, SENT_AT, FAILED_AT)
                },
                with(COMPANY_MEMBERSHIP_INVITATION_PERMISSIONS) { latestRows(this, INVITATION_ID.`in`(invitationIds), CREATED_AT) },
                with(
                    COMPANY_MEMBERSHIP_REQUESTS,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), DECISION_AT, CREATED_AT, UPDATED_AT, COMPLETED_AT) },
                with(COMPANY_MEMBERSHIP_REQUEST_APPLIED_PERMISSIONS) { latestRows(this, REQUEST_ID.`in`(requestIds), CREATED_AT) },
                with(
                    COMPANY_PROFILE_CHANGE_PROPOSALS,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), DETECTED_AT, CREATED_AT, UPDATED_AT) },
                with(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS) {
                    latestRows(this, COMPANY_ID.eq(sourceCompanyId), DECIDED_AT, CREATED_AT, UPDATED_AT, INVALIDATED_AT)
                },
                with(COMPANY_PROFILE_REPORT_PROJECTION_STATES) {
                    latestRows(this, COMPANY_ID.eq(sourceCompanyId), LAST_SNAPSHOT_PROCESSED_AT, CREATED_AT, UPDATED_AT)
                },
                with(
                    COMPANY_PUBLIC_CERTIFICATION_PROVENANCES,
                ) { latestRows(this, CERTIFICATION_VALUE_ID.`in`(certificationIds), OBSERVED_AT, CREATED_AT) },
                with(COMPANY_PUBLIC_CERTIFICATION_VALUES) {
                    latestRows(this, COMPANY_ID.eq(sourceCompanyId), CONFIRMED_AT, DEACTIVATED_AT, CREATED_AT, UPDATED_AT)
                },
                with(
                    COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), VALID_FROM, VALID_TO, CREATED_AT) },
                with(
                    UNVERIFIED_COMPANY_REGISTRATION_REQUESTS,
                ) { latestRows(this, COMPANY_ID.eq(sourceCompanyId), CREATED_AT, COMPLETED_AT) },
            )
        val occurredTimes = sources.reduce { left, right -> left.unionAll(right) }.asTable("owned_occurred_times")
        val occurredAt = requireNotNull(occurredTimes.field("occurred_at", OffsetDateTime::class.java))
        return dsl.select(DSL.max(occurredAt)).from(occurredTimes).fetchOne(0, OffsetDateTime::class.java)
    }

    /** 명시한 회사 소유 조건과 발생 컬럼만 집계한다. NULL 시각 및 빈 테이블은 다른 자료의 시각 하한을 높이지 않는다. */
    private fun latestRows(
        table: Table<*>,
        owned: Condition,
        vararg occurredAt: Field<OffsetDateTime?>,
    ): Select<Record1<OffsetDateTime?>> =
        dsl
            .select(
                DSL.max(DSL.greatest(occurredAt.first(), *occurredAt.drop(1).toTypedArray())).`as`("occurred_at"),
            ).from(table)
            .where(owned)
}
