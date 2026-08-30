package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalInvalidationReason
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

/** 한 거래 안에서 번호 정정 전의 미결 변경 제안만 결정 불가 상태로 끝낸다. */
@Component
class CompanyProfileProposalInvalidationWriter {
    fun invalidatePending(
        tx: DSLContext,
        companyId: Long,
        invalidatedAt: OffsetDateTime,
    ): CompanyProfileProposalInvalidationWriteResult {
        require(companyId > 0L) { "회사 ID는 양수여야 합니다." }

        // 먼저 미결 항목을 잠가 다른 결정과 충돌하지 않게 한 뒤 번호 정정 사유를 기록하고 제안 묶음 상태를 다시 계산한다.
        val items =
            tx
                .select(
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CREATED_AT,
                    COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT,
                ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.COMPANY_ID.eq(companyId))
                .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                .orderBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID.asc())
                .forUpdate()
                .fetch()
        if (items.isEmpty()) return CompanyProfileProposalInvalidationWriteResult(0, 0)

        val effectiveAt =
            maxOf(
                invalidatedAt,
                items.maxOf { item ->
                    maxOf(
                        required(item[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.CREATED_AT]),
                        required(item[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT]),
                    )
                },
            )
        items.forEach { item ->
            val updated =
                tx
                    .update(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
                    .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS, CompanyProfileProposalItemStatus.INVALIDATED.name)
                    .set(
                        COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INVALIDATION_REASON,
                        CompanyProfileProposalInvalidationReason.BUSINESS_NUMBER_CORRECTED.name,
                    ).set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.INVALIDATED_AT, effectiveAt)
                    .set(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.UPDATED_AT, effectiveAt)
                    .set(
                        COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION,
                        required(item[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.VERSION]) + 1L,
                    ).where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID.eq(required(item[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.ID])))
                    .and(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS.eq(CompanyProfileProposalItemStatus.PENDING.name))
                    .execute()
            if (updated != 1) persistenceError("미결 변경 제안을 무효화할 수 없습니다.")
        }

        val proposalIds =
            items
                .map { required(it[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID]) }
                .distinct()
                .sorted()
        val counts = itemStatusCounts(tx, proposalIds)
        proposalIds.forEach { proposalId ->
            val status = CompanyProfileProposalPolicy.aggregateStatus(counts[proposalId] ?: persistenceError("제안 항목이 없습니다."))
            val updated =
                tx
                    .update(COMPANY_PROFILE_CHANGE_PROPOSALS)
                    .set(COMPANY_PROFILE_CHANGE_PROPOSALS.STATUS, status.name)
                    .set(COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION, COMPANY_PROFILE_CHANGE_PROPOSALS.VERSION.plus(1L))
                    .set(
                        COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT,
                        DSL.greatest(COMPANY_PROFILE_CHANGE_PROPOSALS.UPDATED_AT, DSL.inline(effectiveAt)),
                    ).where(COMPANY_PROFILE_CHANGE_PROPOSALS.ID.eq(proposalId))
                    .and(COMPANY_PROFILE_CHANGE_PROPOSALS.COMPANY_ID.eq(companyId))
                    .execute()
            if (updated != 1) persistenceError("변경 제안 상태를 갱신할 수 없습니다.")
        }
        return CompanyProfileProposalInvalidationWriteResult(items.size, proposalIds.size)
    }

    private fun itemStatusCounts(
        tx: DSLContext,
        proposalIds: List<UUID>,
    ): Map<UUID, Map<CompanyProfileProposalItemStatus, Int>> {
        val itemCount = DSL.count()
        return tx
            .select(
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID,
                COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS,
                itemCount,
            ).from(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS)
            .where(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID.`in`(proposalIds))
            .groupBy(COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID, COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS)
            .fetch()
            .groupBy { required(it[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.PROPOSAL_ID]) }
            .mapValues { (_, records) ->
                records.associate { record ->
                    enumValue<CompanyProfileProposalItemStatus>(required(record[COMPANY_PROFILE_CHANGE_PROPOSAL_ITEMS.STATUS])) to
                        required(record[itemCount])
                }
            }
    }

    private fun <T : Any> required(value: T?): T = value ?: persistenceError("변경 제안 상태가 올바르지 않습니다.")

    private inline fun <reified T : Enum<T>> enumValue(value: String): T =
        runCatching { enumValueOf<T>(value) }.getOrElse { persistenceError("변경 제안 상태가 올바르지 않습니다.") }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}

data class CompanyProfileProposalInvalidationWriteResult(
    val invalidatedItemCount: Int,
    val updatedProposalCount: Int,
)
