package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileCertificationEffectivePersistencePort
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationCurrent
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_PROVENANCES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** certification stable aggregate와 version history, observation provenance를 함께 저장한다. */
@Repository
class CompanyProfileCertificationEffectivePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileCertificationEffectivePersistencePort {
    override fun findAll(companyId: Long): List<CompanyProfileCertificationCurrent> =
        dsl
            .select(
                COMPANY_PUBLIC_CERTIFICATION_VALUES.ID,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE,
                COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ID,
            ).from(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .join(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
            .on(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID.eq(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_TO.isNull)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(companyId))
            .orderBy(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE.asc())
            .fetch(::toCurrent)

    override fun insertInitial(
        companyId: Long,
        candidate: CompanyProfileCertificationCandidate,
        now: OffsetDateTime,
    ) = insertInitial(dsl, companyId, candidate, now)

    /** 상위 jOOQ callback transaction에 AUTO_INITIAL certification과 history·provenance를 기록한다. */
    fun insertInitial(
        tx: DSLContext,
        companyId: Long,
        candidate: CompanyProfileCertificationCandidate,
        now: OffsetDateTime,
    ) {
        val valueId = UUID.randomUUID()
        tx
            .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.ID, valueId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID, companyId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE, candidate.type.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS, candidate.status.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE, CompanyProfileValueSource.AUTO_INITIAL.name)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_ID, candidate.snapshotId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_OBSERVATION_ID, candidate.observationId)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_DATE, candidate.snapshotDate)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION, INITIAL_VERSION)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE, true)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT, now)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.CREATED_AT, now)
            .set(COMPANY_PUBLIC_CERTIFICATION_VALUES.UPDATED_AT, now)
            .execute()
        val historyId =
            required(
                tx
                    .insertInto(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_VALUE_ID, valueId)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.COMPANY_ID, companyId)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CERTIFICATION_TYPE, candidate.type.name)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ACTION, "ADD")
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.AFTER_STATUS, candidate.status.name)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.RESULTING_VERSION, INITIAL_VERSION)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALUE_SOURCE, CompanyProfileValueSource.AUTO_INITIAL.name)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.SOURCE_SNAPSHOT_ID, candidate.snapshotId)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.SOURCE_OBSERVATION_ID, candidate.observationId)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.VALID_FROM, now)
                    .set(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.CREATED_AT, now)
                    .returningResult(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ID)
                    .fetchOne(COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ID),
                "certification initial history ID가 없습니다.",
            )
        insertProvenance(tx, valueId, historyId, candidate, now)
    }

    override fun addProvenance(
        current: CompanyProfileCertificationCurrent,
        candidate: CompanyProfileCertificationCandidate,
        now: OffsetDateTime,
    ) {
        insertProvenance(dsl, current.id, current.openHistoryId, candidate, now)
    }

    private fun insertProvenance(
        tx: DSLContext,
        valueId: UUID,
        historyId: Long,
        candidate: CompanyProfileCertificationCandidate,
        now: OffsetDateTime,
    ) {
        tx
            .insertInto(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.CERTIFICATION_VALUE_ID, valueId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.CERTIFICATION_HISTORY_ID, historyId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.SOURCE_SNAPSHOT_ID, candidate.snapshotId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.SOURCE_OBSERVATION_ID, candidate.observationId)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.OBSERVED_AT, now)
            .set(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.CREATED_AT, now)
            .onConflict(COMPANY_PUBLIC_CERTIFICATION_PROVENANCES.SOURCE_OBSERVATION_ID)
            .doNothing()
            .execute()
    }

    private fun toCurrent(record: Record): CompanyProfileCertificationCurrent =
        CompanyProfileCertificationCurrent(
            id = required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.ID], "certification effective ID가 없습니다."),
            type =
                enumValue<ProcurementCompanyCertificationType>(
                    record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE],
                    "certification type이 올바르지 않습니다.",
                ),
            status =
                enumValue<CompanyProfileCertificationStatus>(
                    record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS],
                    "certification status가 올바르지 않습니다.",
                ),
            valueSource =
                enumValue<CompanyProfileValueSource>(
                    record[COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE],
                    "certification value source가 올바르지 않습니다.",
                ),
            version = required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION], "certification version이 없습니다."),
            openHistoryId = required(record[COMPANY_PUBLIC_CERTIFICATION_VALUE_HISTORY.ID], "certification open history가 없습니다."),
            isActive = required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE], "certification active 상태가 없습니다."),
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
