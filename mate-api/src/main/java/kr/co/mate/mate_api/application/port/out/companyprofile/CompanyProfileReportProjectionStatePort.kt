package kr.co.mate.mate_api.application.port.out.companyprofile

import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** 회사 lock과 마지막 authoritative report cursor를 소유하는 persistence port다. */
interface CompanyProfileReportProjectionStatePort {
    /** active company row를 잠그고 현재 projection cursor를 반환한다. */
    fun lockCompanyAndFindState(companyId: Long): CompanyProfileReportProjectionLockResult

    /** 회사 lock 아래에서 마지막 snapshot cursor를 insert 또는 version 증가 update한다. */
    fun save(command: SaveCompanyProfileReportProjectionStateCommand)
}

/** company row lock 성공과 동시 soft-delete를 구분하는 결과다. */
sealed interface CompanyProfileReportProjectionLockResult {
    /** active company가 없어 projection을 중단한 결과다. */
    data object CompanyNotFound : CompanyProfileReportProjectionLockResult

    /** company lock을 보유하며 cursor가 아직 없을 수도 있는 결과다. */
    data class Locked(
        val state: CompanyProfileReportProjectionState?,
    ) : CompanyProfileReportProjectionLockResult
}

/** 마지막 처리 snapshot의 결정적 순서를 보존하는 projection cursor다. */
data class CompanyProfileReportProjectionState(
    val companyId: Long,
    val snapshotId: UUID,
    val snapshotDate: LocalDate,
    val processedAt: OffsetDateTime,
    val version: Long,
)

/** 회사별 projection cursor를 전진시키는 command다. */
data class SaveCompanyProfileReportProjectionStateCommand(
    val companyId: Long,
    val snapshotId: UUID,
    val snapshotDate: LocalDate,
    val processedAt: OffsetDateTime,
    val expectedVersion: Long?,
    val now: OffsetDateTime,
)
