package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadPort
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PUBLIC_CERTIFICATION_VALUES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository

/** active certification current row만 typed read model로 변환한다. */
@Repository
class CompanyPublicCertificationQueryPersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyPublicCertificationReadPort {
    override fun findActive(
        companyId: Long,
        limit: Int,
    ): List<CompanyPublicCertificationReadModel> =
        dsl
            .select(
                COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_DATE,
                COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT,
            ).from(COMPANY_PUBLIC_CERTIFICATION_VALUES)
            .where(COMPANY_PUBLIC_CERTIFICATION_VALUES.COMPANY_ID.eq(companyId))
            .and(COMPANY_PUBLIC_CERTIFICATION_VALUES.IS_ACTIVE.isTrue)
            .orderBy(COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE.asc())
            .limit(limit)
            .fetch(::toReadModel)

    private fun toReadModel(record: Record): CompanyPublicCertificationReadModel =
        CompanyPublicCertificationReadModel(
            type = enumValue(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_TYPE], "certification type이 올바르지 않습니다."),
            status = enumValue(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CERTIFICATION_STATUS], "certification 상태가 올바르지 않습니다."),
            version = positiveVersion(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.VERSION], "certification version이 올바르지 않습니다."),
            source = enumValue(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.VALUE_SOURCE], "certification 출처가 올바르지 않습니다."),
            snapshotDate = record[COMPANY_PUBLIC_CERTIFICATION_VALUES.SOURCE_SNAPSHOT_DATE],
            confirmedAt = required(record[COMPANY_PUBLIC_CERTIFICATION_VALUES.CONFIRMED_AT], "certification 확정시각이 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun positiveVersion(
        value: Long?,
        message: String,
    ): Long = required(value, message).takeIf { it > 0L } ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
