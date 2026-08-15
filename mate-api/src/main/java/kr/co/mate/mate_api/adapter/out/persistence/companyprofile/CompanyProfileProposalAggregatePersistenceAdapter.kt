package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** Source별 생성 adapter에서 공유하는 proposal aggregate 상태 저장소다. */
@Repository
class CompanyProfileProposalAggregatePersistenceAdapter(
    private val dsl: DSLContext,
) : CompanyProfileProposalAggregatePersistencePort {
    override fun findItemStatusCounts(proposalIds: Set<UUID>): Map<UUID, Map<CompanyProfileProposalItemStatus, Int>> {
        if (proposalIds.isEmpty()) return emptyMap()
        return dsl
            .select(
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID,
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS,
                DSL.count(),
            ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID.`in`(proposalIds))
            .groupBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID, COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS)
            .fetch()
            .groupBy { required(it[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID]) }
            .mapValues { (_, records) ->
                records.associate { record ->
                    enumValue<CompanyProfileProposalItemStatus>(required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS])) to
                        required(record[DSL.count()])
                }
            }
    }

    override fun updateStatus(
        proposalId: UUID,
        status: CompanyProfileProposalStatus,
        now: OffsetDateTime,
    ) {
        val updated =
            dsl
                .update(COMPANY_PROFILE_CHANGE_PROPOSALS)
                .set(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS, status.name)
                .set(COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION, COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION.plus(1L))
                .set(COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT, now)
                .where(COMPANY_PROFILE_CHANGE_PROPOSALS.ID.eq(proposalId))
                .execute()
        if (updated != 1) persistenceError()
    }

    private fun <T : Any> required(value: T?): T = value ?: persistenceError()

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }.getOrElse { persistenceError() }

    private fun persistenceError(): Nothing =
        throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "proposal aggregate 상태가 올바르지 않습니다.")
}
