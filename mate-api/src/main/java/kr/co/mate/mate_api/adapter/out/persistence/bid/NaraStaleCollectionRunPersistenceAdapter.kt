package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunOperation
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraStaleCollectionRunPort
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_ATTEMPTS
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
class NaraStaleCollectionRunPersistenceAdapter(
    private val dsl: DSLContext,
) : NaraStaleCollectionRunPort {
    override fun findOpenOperations(
        createdBefore: OffsetDateTime,
        limit: Int,
    ): List<NaraStaleCollectionRunOperation> {
        val run = NARA_COLLECTION_RUNS
        val operation = NARA_COLLECTION_RUN_OPERATIONS
        val attempt = NARA_RANGE_COLLECTION_ATTEMPTS
        return dsl
            .select(operation.COLLECTION_RUN_ID, operation.OPERATION)
            .from(operation)
            .join(run)
            .on(run.ID.eq(operation.COLLECTION_RUN_ID))
            .where(
                operation.STATUS.`in`(
                    NaraCollectionRunOperationStatus.PENDING.name,
                    NaraCollectionRunOperationStatus.RUNNING.name,
                ),
            ).and(operation.DELETED_AT.isNull)
            .and(run.DELETED_AT.isNull)
            .and(run.CREATED_AT.lt(createdBefore))
            .and(
                DSL.notExists(
                    DSL
                        .selectOne()
                        .from(attempt)
                        .where(
                            attempt.COLLECTION_RUN_ID
                                .eq(run.ID)
                                .or(attempt.COLLECTION_RUN_KEY.eq(run.COLLECTION_RUN_KEY)),
                        ),
                ),
            ).orderBy(operation.COLLECTION_RUN_ID, operation.ID)
            .limit(limit)
            .fetch { record ->
                NaraStaleCollectionRunOperation(
                    collectionRunId = requireNotNull(record[operation.COLLECTION_RUN_ID]),
                    operation = NaraCollectionRunOperation.valueOf(requireNotNull(record[operation.OPERATION])),
                )
            }
    }
}
