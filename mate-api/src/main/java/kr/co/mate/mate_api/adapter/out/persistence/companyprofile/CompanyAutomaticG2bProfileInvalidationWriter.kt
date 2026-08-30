package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyConstructionCapabilityEntriesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyPublicCertificationValuesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_REPORT_PROJECTION_STATES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime

/** 사업자번호를 바로잡을 때 조달청 보고서에서 자동 반영한 공사역량과 기업인증만 해제한다. */
@Component
class CompanyAutomaticG2bProfileInvalidationWriter {
    /** 상위 거래 안에서 자동값을 이력과 함께 닫고 새 번호 보고서를 처음부터 다시 읽게 한다. */
    fun invalidate(
        tx: DSLContext,
        companyId: Long,
        now: OffsetDateTime,
    ): CompanyAutomaticG2bProfileInvalidationResult {
        // 먼저 공사역량과 기업인증을 기록 ID 순서대로 잠가 자동값만 닫는다.
        // 마지막에는 새 번호의 보고서를 다시 처리할 수 있게 한다.
        val capabilities = lockCapabilities(tx, companyId)
        capabilities.forEach { removeCapability(tx, it, now) }
        val certifications = lockCertifications(tx, companyId)
        certifications.forEach { removeCertification(tx, it, now) }
        val cursorReset = resetCursor(tx, companyId)
        return CompanyAutomaticG2bProfileInvalidationResult(capabilities.size, certifications.size, cursorReset)
    }

    private fun lockCapabilities(
        tx: DSLContext,
        companyId: Long,
    ): List<CompanyConstructionCapabilityEntriesRecord> =
        tx
            .selectFrom(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(companyId))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE.eq(AUTO_INITIAL))
            .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE.isTrue)
            .orderBy(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID)
            .forUpdate()
            .fetch()

    private fun removeCapability(
        tx: DSLContext,
        current: CompanyConstructionCapabilityEntriesRecord,
        now: OffsetDateTime,
    ) {
        val id = required(current.id, "자동 공사역량 ID가 없습니다.")
        val version = required(current.version, "자동 공사역량 버전이 없습니다.")
        val closed =
            tx
                .update(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_TO, now)
                .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CAPABILITY_ENTRY_ID.eq(id))
                .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 자동 공사역량 이력을 하나로 확인할 수 없습니다.")
        val updated =
            tx
                .update(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE, false)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION, version + 1L)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DEACTIVATED_AT, now)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.UPDATED_AT, now)
                .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID.eq(id))
                .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION.eq(version))
                .and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE.isTrue)
                .execute()
        if (updated != 1) persistenceError("자동 공사역량 해제 상태가 다른 요청과 충돌했습니다.")
        val inserted =
            tx
                .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CAPABILITY_ENTRY_ID, id)
                .set(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.COMPANY_ID,
                    required(current.companyId, "자동 공사역량 회사 ID가 없습니다."),
                ).set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.DISPLAY_INDUSTRY_ID, current.displayIndustryId)
                .set(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.NORMALIZED_SOURCE_NAME,
                    required(current.normalizedSourceName, "자동 공사역량 이름이 없습니다."),
                ).set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ACTION, "REMOVE")
                .set(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_AMOUNT_KRW,
                    required(current.amountKrw, "자동 공사역량 금액이 없습니다."),
                ).setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_AMOUNT_KRW)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_REPRESENTATIVE_LICENSE, current.representativeLicense)
                .setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_REPRESENTATIVE_LICENSE)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.BEFORE_ASSESSMENT_YEAR, current.assessmentYear)
                .setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_ASSESSMENT_YEAR)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.RESULTING_VERSION, version + 1L)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALUE_SOURCE, AUTO_INITIAL)
                .set(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.SOURCE_SNAPSHOT_ID,
                    required(current.sourceSnapshotId, "자동 공사역량 보고서 ID가 없습니다."),
                ).set(
                    COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.SOURCE_OBSERVATION_ID,
                    required(current.sourceObservationId, "자동 공사역량 관측 ID가 없습니다."),
                ).set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_FROM, now)
                .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("자동 공사역량 해제 이력을 저장할 수 없습니다.")
    }

    private fun lockCertifications(
        tx: DSLContext,
        companyId: Long,
    ): List<CompanyPublicCertificationValuesRecord> =
        tx
            .selectFrom(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(companyId))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE.eq(AUTO_INITIAL))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE.isTrue)
            .orderBy(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID)
            .forUpdate()
            .fetch()

    private fun removeCertification(
        tx: DSLContext,
        current: CompanyPublicCertificationValuesRecord,
        now: OffsetDateTime,
    ) {
        val id = required(current.id, "자동 기업인증 ID가 없습니다.")
        val version = required(current.version, "자동 기업인증 버전이 없습니다.")
        val closed =
            tx
                .update(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_TO, now)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID.eq(id))
                .and(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_TO.isNull)
                .execute()
        if (closed != 1) persistenceError("현재 자동 기업인증 이력을 하나로 확인할 수 없습니다.")
        val updated =
            tx
                .update(COMPANY_PUBLIC_CERTIFICATION_VALUES)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE, false)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION, version + 1L)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.DEACTIVATED_AT, now)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.UPDATED_AT, now)
                .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID.eq(id))
                .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION.eq(version))
                .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE.isTrue)
                .execute()
        if (updated != 1) persistenceError("자동 기업인증 해제 상태가 다른 요청과 충돌했습니다.")
        val inserted =
            tx
                .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID, id)
                .set(
                    COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.COMPANY_ID,
                    required(current.companyId, "자동 기업인증 회사 ID가 없습니다."),
                ).set(
                    COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_TYPE,
                    required(current.certificationType, "자동 기업인증 종류가 없습니다."),
                ).set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ACTION, "REMOVE")
                .set(
                    COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.BEFORE_STATUS,
                    required(current.certificationStatus, "자동 기업인증 상태가 없습니다."),
                ).setNull(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.AFTER_STATUS)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.RESULTING_VERSION, version + 1L)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALUE_SOURCE, AUTO_INITIAL)
                .set(
                    COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.SOURCE_SNAPSHOT_ID,
                    required(current.sourceSnapshotId, "자동 기업인증 보고서 ID가 없습니다."),
                ).set(
                    COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.SOURCE_OBSERVATION_ID,
                    required(current.sourceObservationId, "자동 기업인증 관측 ID가 없습니다."),
                ).set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_FROM, now)
                .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CREATED_AT, now)
                .execute()
        if (inserted != 1) persistenceError("자동 기업인증 해제 이력을 저장할 수 없습니다.")
    }

    private fun resetCursor(
        tx: DSLContext,
        companyId: Long,
    ): Boolean {
        val locked =
            tx
                .select(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID)
                .from(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
                .where(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE.eq(G2B_REPORT))
                .forUpdate()
                .fetchOne() ?: return false
        return tx
            .deleteFrom(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
            .where(
                COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID.eq(
                    required(
                        locked[COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID],
                        "보고서 재조회 위치의 회사 ID가 없습니다.",
                    ),
                ),
            ).and(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE.eq(G2B_REPORT))
            .execute() == 1
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val AUTO_INITIAL = "AUTO_INITIAL"
        const val G2B_REPORT = "G2B_REPORT"
    }
}

data class CompanyAutomaticG2bProfileInvalidationResult(
    val removedCapabilities: Int,
    val removedCertifications: Int,
    val cursorReset: Boolean,
)
