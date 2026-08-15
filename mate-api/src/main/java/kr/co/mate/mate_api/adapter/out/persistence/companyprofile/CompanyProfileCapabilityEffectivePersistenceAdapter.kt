package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCapabilityEffectivePersistencePort
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCapabilityKey
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** capability stable aggregate와 version history, observation provenance를 함께 저장한다. */
@Repository
class CompanyProfileCapabilityEffectivePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileCapabilityEffectivePersistencePort {
    override fun findAll(companyId: Long): List<CompanyProfileCapabilityCurrent> =
        dsl
            .select(
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE,
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ID,
            ).from(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .join(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
            .on(
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CAPABILITY_ENTRY_ID
                    .eq(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID),
            ).and(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_TO.isNull)
            .where(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID.eq(companyId))
            .orderBy(
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID.asc(),
                COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME.asc(),
            ).fetch(::toCurrent)

    override fun insertInitial(
        companyId: Long,
        candidate: CompanyProfileCapabilityCandidate,
        now: OffsetDateTime,
    ) = insertInitial(dsl, companyId, candidate, now)

    /** 상위 jOOQ callback transaction에 AUTO_INITIAL capability와 history·provenance를 기록한다. */
    fun insertInitial(
        tx: DSLContext,
        companyId: Long,
        candidate: CompanyProfileCapabilityCandidate,
        now: OffsetDateTime,
    ) {
        val entryId = UUID.randomUUID()
        tx
            .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID, entryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.COMPANY_ID, companyId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID, candidate.key.displayIndustryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME, candidate.key.normalizedSourceName)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME, candidate.assessmentSubjectName)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW, candidate.amountKrw.toBigIntegerExact())
            .setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE, candidate.representativeLicense)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_SNAPSHOT_DATE, candidate.snapshotDate)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE, CompanyProfileValueSource.AUTO_INITIAL.name)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_SNAPSHOT_ID, candidate.snapshotId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.SOURCE_OBSERVATION_ID, candidate.observationId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION, INITIAL_VERSION)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE, true)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CONFIRMED_AT, now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.CREATED_AT, now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.UPDATED_AT, now)
            .execute()
        val historyId =
            required(
                tx
                    .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CAPABILITY_ENTRY_ID, entryId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.COMPANY_ID, companyId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.DISPLAY_INDUSTRY_ID, candidate.key.displayIndustryId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.NORMALIZED_SOURCE_NAME, candidate.key.normalizedSourceName)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ACTION, "ADD")
                    .set(
                        COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_AMOUNT_KRW,
                        candidate.amountKrw.toBigIntegerExact(),
                    ).set(
                        COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_REPRESENTATIVE_LICENSE,
                        candidate.representativeLicense,
                    ).setNull(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.AFTER_ASSESSMENT_YEAR)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.RESULTING_VERSION, INITIAL_VERSION)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALUE_SOURCE, CompanyProfileValueSource.AUTO_INITIAL.name)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.SOURCE_SNAPSHOT_ID, candidate.snapshotId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.SOURCE_OBSERVATION_ID, candidate.observationId)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.VALID_FROM, now)
                    .set(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.CREATED_AT, now)
                    .returningResult(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ID)
                    .fetchOne(COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ID),
                "capability initial history ID가 없습니다.",
            )
        insertProvenance(tx, entryId, historyId, candidate, now)
    }

    override fun addProvenance(
        current: CompanyProfileCapabilityCurrent,
        candidate: CompanyProfileCapabilityCandidate,
        now: OffsetDateTime,
    ) {
        insertProvenance(dsl, current.id, current.openHistoryId, candidate, now)
    }

    private fun insertProvenance(
        tx: DSLContext,
        entryId: UUID,
        historyId: Long,
        candidate: CompanyProfileCapabilityCandidate,
        now: OffsetDateTime,
    ) {
        tx
            .insertInto(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.CAPABILITY_ENTRY_ID, entryId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.CAPABILITY_HISTORY_ID, historyId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.SOURCE_SNAPSHOT_ID, candidate.snapshotId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.SOURCE_OBSERVATION_ID, candidate.observationId)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.OBSERVED_AT, now)
            .set(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.CREATED_AT, now)
            .onConflict(COMPANY_CONSTRUCTION_CAPABILITY_PROVENANCES.SOURCE_OBSERVATION_ID)
            .doNothing()
            .execute()
    }

    private fun toCurrent(record: Record): CompanyProfileCapabilityCurrent =
        CompanyProfileCapabilityCurrent(
            id = required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ID], "capability effective ID가 없습니다."),
            key =
                CompanyProfileCapabilityKey(
                    displayIndustryId =
                        required(
                            record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.DISPLAY_INDUSTRY_ID],
                            "capability effective industry ID가 없습니다.",
                        ),
                    normalizedSourceName =
                        required(
                            record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.NORMALIZED_SOURCE_NAME],
                            "capability effective source key가 없습니다.",
                        ),
                ),
            assessmentSubjectName =
                required(
                    record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_SUBJECT_NAME],
                    "capability effective 표시명이 없습니다.",
                ),
            amountKrw =
                required(
                    record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.AMOUNT_KRW],
                    "capability effective 금액이 없습니다.",
                ).toBigDecimal(),
            assessmentYear = record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.ASSESSMENT_YEAR]?.toInt(),
            representativeLicense = record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.REPRESENTATIVE_LICENSE],
            valueSource = enumValue(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VALUE_SOURCE], "capability value source가 올바르지 않습니다."),
            version = required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.VERSION], "capability effective version이 없습니다."),
            openHistoryId = required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRY_HISTORY.ID], "capability open history가 없습니다."),
            isActive = required(record[COMPANY_CONSTRUCTION_CAPABILITY_ENTRIES.IS_ACTIVE], "capability active 상태가 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val INITIAL_VERSION = 1L
    }
}
