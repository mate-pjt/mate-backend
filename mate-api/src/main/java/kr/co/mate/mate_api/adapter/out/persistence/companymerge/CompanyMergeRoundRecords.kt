package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendState
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeSendRoundsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_MEMBER_DECISIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_REPRESENTATIVE_APPROVALS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_SEND_ROUNDS
import org.jooq.Condition
import org.jooq.DSLContext
import java.time.OffsetDateTime
import java.util.UUID

/** 같은 case 잠금을 사용하는 writer들이 발송 이력과 현재 회차 참조를 함께 저장한다. */
internal class CompanyMergeRoundRecords(
    private val dsl: DSLContext,
) {
    /** 같은 사건의 같은 종류에 속한 회차만 읽으며 다른 회차는 반환하지 않는다. */
    fun find(
        caseId: Long,
        kind: CompanyMergeSendKind,
        id: Long?,
    ): CompanyMergeSendRoundsRecord? =
        id?.let {
            dsl
                .selectFrom(COMPANY_MERGE_SEND_ROUNDS)
                .where(roundIdentity(caseId, kind, it))
                .fetchOne()
        }

    private fun roundIdentity(
        caseId: Long,
        kind: CompanyMergeSendKind,
        id: Long,
    ): Condition =
        COMPANY_MERGE_SEND_ROUNDS.ID
            .eq(id)
            .and(COMPANY_MERGE_SEND_ROUNDS.CASE_ID.eq(caseId))
            .and(COMPANY_MERGE_SEND_ROUNDS.KIND.eq(kind.name))

    /** 최초 발송 또는 명시적 재발송을 기록한다. caller가 case 잠금과 전체 transaction을 소유한다. */
    fun insert(
        caseId: Long,
        kind: CompanyMergeSendKind,
        actor: Long,
        membership: Long,
        message: String?,
        now: OffsetDateTime,
        previousId: Long? = null,
        commandId: UUID? = null,
        commandRevision: Long? = null,
    ): Long {
        val id =
            dsl
                .insertInto(COMPANY_MERGE_SEND_ROUNDS)
                .set(COMPANY_MERGE_SEND_ROUNDS.CASE_ID, caseId)
                .set(COMPANY_MERGE_SEND_ROUNDS.KIND, kind.name)
                .set(COMPANY_MERGE_SEND_ROUNDS.STATE, "ACTIVE")
                .set(COMPANY_MERGE_SEND_ROUNDS.SENT_BY_ACCOUNT_ID, actor)
                .set(COMPANY_MERGE_SEND_ROUNDS.SENT_BY_MEMBERSHIP_ID, membership)
                .set(COMPANY_MERGE_SEND_ROUNDS.MESSAGE, message)
                .set(COMPANY_MERGE_SEND_ROUNDS.SENT_AT, now)
                .set(COMPANY_MERGE_SEND_ROUNDS.PREVIOUS_ROUND_ID, previousId)
                .set(COMPANY_MERGE_SEND_ROUNDS.COMMAND_ID, commandId)
                .set(COMPANY_MERGE_SEND_ROUNDS.COMMAND_REVISION, commandRevision)
                .returning(COMPANY_MERGE_SEND_ROUNDS.ID)
                .fetchOne()!!
                .id!!
        val idField =
            if (kind ==
                CompanyMergeSendKind.REQUEST
            ) {
                COMPANY_MERGE_CASES.REQUEST_ROUND_ID
            } else {
                COMPANY_MERGE_CASES.PROPOSAL_ROUND_ID
            }
        val stateField =
            if (kind ==
                CompanyMergeSendKind.REQUEST
            ) {
                COMPANY_MERGE_CASES.REQUEST_ROUND_STATE
            } else {
                COMPANY_MERGE_CASES.PROPOSAL_ROUND_STATE
            }
        dsl
            .update(COMPANY_MERGE_CASES)
            .set(idField, id)
            .set(stateField, "ACTIVE")
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .execute()
        return id
    }

    /** 활성 회차만 종료하고 발신자와 다른 실제 철회 실행자를 기록한다. */
    fun close(
        case: CompanyMergeCasesRecord,
        kind: CompanyMergeSendKind,
        state: CompanyMergeSendState,
        now: OffsetDateTime,
        actor: Long? = null,
        membership: Long? = null,
    ) {
        val id = if (kind == CompanyMergeSendKind.REQUEST) case.requestRoundId else case.proposalRoundId
        if (id == null) return
        val caseId = requireNotNull(case.id)
        val changed =
            dsl
                .update(COMPANY_MERGE_SEND_ROUNDS)
                .set(COMPANY_MERGE_SEND_ROUNDS.STATE, state.name)
                .set(COMPANY_MERGE_SEND_ROUNDS.CLOSED_AT, now)
                .set(COMPANY_MERGE_SEND_ROUNDS.WITHDRAWN_BY_ACCOUNT_ID, actor)
                .set(COMPANY_MERGE_SEND_ROUNDS.WITHDRAWN_BY_MEMBERSHIP_ID, membership)
                .where(roundIdentity(caseId, kind, id))
                .and(COMPANY_MERGE_SEND_ROUNDS.STATE.eq("ACTIVE"))
                .execute()
        if (changed == 0) {
            val round = checkNotNull(find(caseId, kind, id)) { "현재 발송 회차의 사건 또는 종류가 일치하지 않습니다." }
            check(round.state != "ACTIVE") { "활성 발송 회차를 종료할 수 없습니다." }
            return
        }
        check(changed == 1) { "여러 발송 회차가 변경되었습니다." }
        val field =
            if (kind ==
                CompanyMergeSendKind.REQUEST
            ) {
                COMPANY_MERGE_CASES.REQUEST_ROUND_STATE
            } else {
                COMPANY_MERGE_CASES.PROPOSAL_ROUND_STATE
            }
        dsl
            .update(COMPANY_MERGE_CASES)
            .set(field, state.name)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .execute()
    }

    /** 검토 초안·자료 선택·대표 동의 중 하나라도 저장됐으면 신청을 되돌리지 않는다. */
    fun progressed(case: CompanyMergeCasesRecord): Boolean =
        case.manualSettingsDecision != "PENDING" ||
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(
                        COMPANY_MERGE_MEMBER_DECISIONS,
                    ).where(COMPANY_MERGE_MEMBER_DECISIONS.CASE_ID.eq(case.id))
                    .and(COMPANY_MERGE_MEMBER_DECISIONS.DECISION.ne("PENDING")),
            ) ||
            dsl.fetchExists(
                dsl
                    .selectOne()
                    .from(
                        COMPANY_MERGE_REPRESENTATIVE_APPROVALS,
                    ).where(COMPANY_MERGE_REPRESENTATIVE_APPROVALS.CASE_ID.eq(case.id)),
            )
}

/** 보존된 최초 신청 시각과 현재 회차의 유효성을 구분한다. */
internal fun CompanyMergeCasesRecord.hasActiveRequest(): Boolean =
    reviewRequestedAt != null && (requestRoundState == null || requestRoundState == "ACTIVE")

/** 최초 제안 이력만 남은 철회·대체 회차는 응답이나 자동 개시 대상이 아니다. */
internal fun CompanyMergeCasesRecord.hasActiveProposal(): Boolean =
    proposedAt != null && (proposalRoundState == null || proposalRoundState == "ACTIVE")

/**
 * 사건의 두 회사를 ID 오름차순으로 먼저 잠근 뒤 사건을 잠근다.
 * 회차 갱신은 사건의 외래 키를 다시 검사할 수 있으므로 양측 요청이 같은 순서로 회사 잠금을 획득한다.
 * 잠금 전 조회는 대상 회사를 찾는 데만 쓰고, 잠금 후 두 회사가 그대로인 사건만 사용한다.
 */
internal fun lockCrossCompanyRoundCase(
    dsl: DSLContext,
    caseId: Long,
    actingCompanyId: Long,
    sourceSide: Boolean,
): CompanyMergeCasesRecord? {
    val initial =
        dsl
            .selectFrom(COMPANY_MERGE_CASES)
            .where(COMPANY_MERGE_CASES.ID.eq(caseId))
            .fetchOne() ?: return null
    val sourceId = initial.sourceCompanyId ?: return null
    val verifiedId = initial.verifiedCompanyId ?: return null
    val senderId = if (sourceSide) sourceId else verifiedId
    if (initial.type != CompanyMergeCaseType.CROSS_COMPANY.name || actingCompanyId != senderId) return null

    val companyIds = listOf(sourceId, verifiedId).distinct().sorted()
    val lockedCompanies =
        dsl
            .select(COMPANIES.ID, COMPANIES.DELETED_AT)
            .from(COMPANIES)
            .where(COMPANIES.ID.`in`(companyIds))
            .orderBy(COMPANIES.ID)
            .forUpdate()
            .fetch()
    if (lockedCompanies.size != companyIds.size ||
        lockedCompanies.none { it.value1() == actingCompanyId && it.value2() == null }
    ) {
        return null
    }

    return dsl
        .selectFrom(COMPANY_MERGE_CASES)
        .where(COMPANY_MERGE_CASES.ID.eq(caseId))
        .forUpdate()
        .fetchOne()
        ?.takeIf {
            it.type == CompanyMergeCaseType.CROSS_COMPANY.name &&
                it.sourceCompanyId == sourceId &&
                it.verifiedCompanyId == verifiedId
        }
}
