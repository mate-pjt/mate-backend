package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.FinalizedCompanyMergeCleanupDiscoveryPort
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.FinalizedCompanyMergeCleanupPolicy
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANIES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CASES
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_CLEANUP_JOBS
import kr.co.mate.mate_api.generated.jooq.tables.references.COMPANY_MERGE_FINALIZED_CLEANUP_JOBS
import kr.co.mate.mate_api.global.logging.AppLog
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime

/** 유한한 ID 순회와 후보별 transaction으로 과거 성공 사건을 안전하게 등록한다. */
@Repository
class FinalizedCompanyMergeCleanupDiscoveryAdapter(
    private val dsl: DSLContext,
    private val registration: FinalizedCompanyMergeCleanupRegistrationWriter,
    transactionManager: PlatformTransactionManager,
) : FinalizedCompanyMergeCleanupDiscoveryPort {
    private val transaction = TransactionTemplate(transactionManager)
    private val policy = FinalizedCompanyMergeCleanupPolicy()
    private val cursorLock = Any()
    private var lastId = 0L
    private var highWatermark = 0L

    override fun discoverBatch(
        limit: Int,
        now: OffsetDateTime,
    ): Int {
        require(limit in 1..1000)
        // 실패한 후보도 순회 위치를 전진시켜 뒤에 있는 정상 사건의 등록 기회를 보장한다.
        val candidates = nextCandidates(limit)
        return candidates.count { caseId ->
            try {
                transaction.execute { registerCandidate(caseId, now) } == true
            } catch (_: RuntimeException) {
                AppLog.error(log, "FINALIZED_CLEANUP_DISCOVERY_FAILED", "성공 정리 후보 등록 실패 caseId=$caseId")
                false
            }
        }
    }

    /** 한 JVM의 동시 호출은 후보 구간 예약만 직렬화한다. 순회 시작 ID 상한을 고정하여 신규 사건이 늘어도 과거 실패 건을 다시 방문한다. */
    private fun nextCandidates(limit: Int): List<Long> =
        synchronized(cursorLock) {
            if (lastId >= highWatermark) {
                lastId = 0L
                highWatermark = dsl.select(DSL.max(COMPANY_MERGE_CASES.ID)).from(COMPANY_MERGE_CASES).fetchOne(0, Long::class.java) ?: 0L
            }
            val ids =
                dsl
                    .select(COMPANY_MERGE_CASES.ID)
                    .from(COMPANY_MERGE_CASES)
                    .join(COMPANIES)
                    .on(COMPANIES.ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID))
                    .where(COMPANY_MERGE_CASES.ID.gt(lastId))
                    .and(COMPANY_MERGE_CASES.ID.le(highWatermark))
                    .and(COMPANY_MERGE_CASES.TYPE.eq(CompanyMergeCaseType.CROSS_COMPANY.name))
                    .and(COMPANY_MERGE_CASES.STATUS.eq(CompanyMergeCaseStatus.FINALIZED.name))
                    .and(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID.ne(COMPANY_MERGE_CASES.VERIFIED_COMPANY_ID))
                    .and(COMPANIES.DELETED_AT.isNotNull)
                    .and(noJob())
                    .orderBy(COMPANY_MERGE_CASES.ID)
                    .limit(limit)
                    .fetch(COMPANY_MERGE_CASES.ID)
                    .filterNotNull()
            lastId = ids.lastOrNull() ?: highWatermark
            ids
        }

    /** 신규와 기존 삭제 작업 모두 사건 및 원본 소유 기준으로 제외해 충돌 후보가 batch를 반복 점유하지 못하게 한다. */
    private fun noJob(): Condition =
        DSL
            .notExists(
                dsl.selectOne().from(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS).where(
                    COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.CASE_ID
                        .eq(COMPANY_MERGE_CASES.ID)
                        .or(COMPANY_MERGE_FINALIZED_CLEANUP_JOBS.SOURCE_COMPANY_ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID)),
                ),
            ).and(
                DSL.notExists(
                    dsl.selectOne().from(COMPANY_MERGE_CLEANUP_JOBS).where(
                        COMPANY_MERGE_CLEANUP_JOBS.CASE_ID
                            .eq(COMPANY_MERGE_CASES.ID)
                            .or(COMPANY_MERGE_CLEANUP_JOBS.SOURCE_COMPANY_ID.eq(COMPANY_MERGE_CASES.SOURCE_COMPANY_ID)),
                    ),
                ),
            )

    /** 후보마다 회사 ID 순서→사건으로 다시 잠가 탐색 이후 최종화·다른 정리가 바꾼 조건을 최신 행에서 검사한다. */
    private fun registerCandidate(
        caseId: Long,
        now: OffsetDateTime,
    ): Boolean {
        val initial = dsl.selectFrom(COMPANY_MERGE_CASES).where(COMPANY_MERGE_CASES.ID.eq(caseId)).fetchOne() ?: return false
        val companyIds = listOf(requireNotNull(initial.sourceCompanyId), requireNotNull(initial.verifiedCompanyId)).distinct().sorted()
        val companies =
            dsl
                .selectFrom(COMPANIES)
                .where(COMPANIES.ID.`in`(companyIds))
                .orderBy(COMPANIES.ID)
                .forUpdate()
                .fetch()
                .associateBy { it.id }
        val case =
            dsl
                .selectFrom(COMPANY_MERGE_CASES)
                .where(COMPANY_MERGE_CASES.ID.eq(caseId))
                .and(noJob())
                .forUpdate()
                .fetchOne() ?: return false
        val source = companies[case.sourceCompanyId] ?: return false
        if (!policy.canRegister(
                enumValueOf(requireNotNull(case.type)),
                enumValueOf(requireNotNull(case.status)),
                requireNotNull(case.sourceCompanyId),
                requireNotNull(case.verifiedCompanyId),
                source.deletedAt != null,
            )
        ) {
            return false
        }
        return registration.register(
            caseId,
            requireNotNull(source.id),
            case.writeTime(now, source.createdAt, source.updatedAt, source.deletedAt),
        )
    }

    private companion object {
        private val log = LoggerFactory.getLogger(FinalizedCompanyMergeCleanupDiscoveryAdapter::class.java)
    }
}
