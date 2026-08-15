package kr.co.mate.mate_api.application.port.out.companyprofile

import java.time.OffsetDateTime
import java.util.UUID

/** 회사 lock과 NARA 업종 projection cursor를 동일 transaction에서 소유하는 경계다. */
interface CompanyIndustryProjectionStatePort {
    /** active company와 마지막 적용 cursor를 company 순서로 잠근다. */
    fun lockCompanyAndFindState(companyId: Long): CompanyIndustryProjectionLockResult

    /** expected version과 run unique로 새 cursor를 저장한다. */
    fun save(command: SaveCompanyIndustryProjectionStateCommand)
}

/** projection 대상 company 존재 여부와 잠긴 cursor를 구분하는 결과다. */
sealed interface CompanyIndustryProjectionLockResult {
    /** apply 사이 company가 사라졌거나 inactive가 된 benign 결과다. */
    data object CompanyNotFound : CompanyIndustryProjectionLockResult

    /** active company를 잠근 뒤 읽은 선택적 기존 cursor다. */
    data class Locked(
        val state: CompanyIndustryProjectionState?,
    ) : CompanyIndustryProjectionLockResult
}

/** 회사에 마지막으로 적용한 NARA run과 optimistic version이다. */
data class CompanyIndustryProjectionState(
    val runId: UUID,
    val stepId: UUID,
    val observedAt: OffsetDateTime,
    val version: Long,
)

/** 동일·stale run 재적용을 막으며 cursor를 저장하는 명령이다. */
data class SaveCompanyIndustryProjectionStateCommand(
    val companyId: Long,
    val runId: UUID,
    val stepId: UUID,
    val observedAt: OffsetDateTime,
    val expectedVersion: Long?,
    val now: OffsetDateTime,
)
