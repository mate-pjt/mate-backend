package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionLockResult
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionState
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionStatePort
import kr.co.mate.mate_api.application.port.out.companyprofile.SaveCompanyProfileReportProjectionStateCommand
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_REPORT_PROJECTION_STATES
import kr.co.mate.mate_api.global.exception.CompanyProfileProjectionErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository

/** active company row lock과 G2B report projection cursor CAS를 구현한다. */
@Repository
class CompanyProfileReportProjectionStatePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileReportProjectionStatePort {
    override fun lockCompanyAndFindState(companyId: Long): CompanyProfileReportProjectionLockResult {
        val companyExists =
            dsl
                .select(COMPANIES.ID)
                .from(COMPANIES)
                .where(COMPANIES.ID.eq(companyId))
                .and(COMPANIES.DELETED_AT.isNull)
                .forUpdate()
                .fetchOne() != null
        if (!companyExists) {
            return CompanyProfileReportProjectionLockResult.CompanyNotFound
        }
        val state =
            dsl
                .selectFrom(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
                .where(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE.eq(SOURCE_G2B_REPORT))
                .fetchOne()
                ?.let(::toState)
        return CompanyProfileReportProjectionLockResult.Locked(state)
    }

    override fun save(command: SaveCompanyProfileReportProjectionStateCommand) {
        if (command.expectedVersion == null) {
            val inserted =
                dsl
                    .insertInto(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID, command.companyId)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE, SOURCE_G2B_REPORT)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_ID, command.snapshotId)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_DATE, command.snapshotDate)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_PROCESSED_AT, command.processedAt)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.VERSION, 1L)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.CREATED_AT, command.now)
                    .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.UPDATED_AT, command.now)
                    .onConflictDoNothing()
                    .execute()
            if (inserted != 1) {
                throw MateException(CompanyProfileProjectionErrorCode.VERSION_CONFLICT)
            }
            return
        }

        val updated =
            dsl
                .update(COMPANY_PROFILE_REPORT_PROJECTION_STATES)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_ID, command.snapshotId)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_DATE, command.snapshotDate)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_PROCESSED_AT, command.processedAt)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.VERSION, command.expectedVersion + 1L)
                .set(COMPANY_PROFILE_REPORT_PROJECTION_STATES.UPDATED_AT, command.now)
                .where(COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID.eq(command.companyId))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_STATES.SOURCE.eq(SOURCE_G2B_REPORT))
                .and(COMPANY_PROFILE_REPORT_PROJECTION_STATES.VERSION.eq(command.expectedVersion))
                .execute()
        if (updated != 1) {
            throw MateException(CompanyProfileProjectionErrorCode.VERSION_CONFLICT)
        }
    }

    private fun toState(record: Record): CompanyProfileReportProjectionState =
        CompanyProfileReportProjectionState(
            companyId = required(record[COMPANY_PROFILE_REPORT_PROJECTION_STATES.COMPANY_ID], "회사 profile projection company ID가 없습니다."),
            snapshotId =
                required(
                    record[COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_ID],
                    "회사 profile projection snapshot ID가 없습니다.",
                ),
            snapshotDate =
                required(
                    record[COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_DATE],
                    "회사 profile projection 날짜가 없습니다.",
                ),
            processedAt =
                required(
                    record[COMPANY_PROFILE_REPORT_PROJECTION_STATES.LAST_SNAPSHOT_PROCESSED_AT],
                    "회사 profile projection 완료시각이 없습니다.",
                ),
            version = required(record[COMPANY_PROFILE_REPORT_PROJECTION_STATES.VERSION], "회사 profile projection version이 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        const val SOURCE_G2B_REPORT = "G2B_REPORT"
    }
}
