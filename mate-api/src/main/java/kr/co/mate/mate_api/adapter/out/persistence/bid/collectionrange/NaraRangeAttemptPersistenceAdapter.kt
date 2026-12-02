package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeAttemptBindSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeAttemptPrepareSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeLeaseRenewSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeNextAttemptSaveCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRequestStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeReservationStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_ATTEMPTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_ATTEMPT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_GROUP_GUARDS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_POLICY_EVENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_REQUESTS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_REQUEST_INTERVALS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_TARGETS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_RANGE_COLLECTION_TARGET_GROUPS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.ZoneId
import java.time.ZoneOffset

/** 호출자가 확보한 group 잠금 뒤 target/attempt를 잠근다. 모든 연결 쓰기는 같은 transaction에서 완료한다. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeAttemptPersistenceAdapter(
    private val dsl: DSLContext,
) : NaraRangeAttemptPort {
    override fun insertNextPrepared(command: NaraRangeNextAttemptSaveCommand): Long {
        val previous = command.previous
        if (previous.attemptNumber == Int.MAX_VALUE) invalid()
        val identity = previous.targetIdentity
        val plan = identity.coveragePlan
        val a = NARA_RANGE_COLLECTION_ATTEMPTS
        val id =
            dsl
                .insertInto(a)
                .set(a.TARGET_ID, identity.targetId)
                .set(a.REQUEST_ID, identity.requestId)
                .set(a.WINDOW_START, plan.windowStart.atOffset(ZoneOffset.UTC))
                .set(a.WINDOW_END_EXCLUSIVE, plan.windowEndExclusive.atOffset(ZoneOffset.UTC))
                .set(a.PAGE_SIZE, plan.pageSize)
                .set(a.QUEUE_DEADLINE_AT, identity.queueDeadlineAt.atOffset(ZoneOffset.UTC))
                .set(a.ATTEMPT_NUMBER, previous.attemptNumber + 1)
                .set(a.COLLECTION_PROFILE, identity.collectionProfile.name)
                .set(a.PREPARED_AT, command.preparedAt.atOffset(ZoneOffset.UTC))
                .set(a.STATUS, "PREPARED")
                .returning(a.ID)
                .fetchOne()
                ?.id ?: invalid()
        val g = NARA_RANGE_COLLECTION_ATTEMPT_GROUPS
        dsl
            .batch(
                plan.expectedGroups.map {
                    dsl
                        .insertInto(g)
                        .set(g.ATTEMPT_ID, id)
                        .set(g.TARGET_ID, identity.targetId)
                        .set(g.SOURCE_OPERATION, it.sourceOperation.name)
                        .set(g.QUERY_TYPE, it.queryType.name)
                },
            ).execute()
        val t = NARA_RANGE_COLLECTION_TARGETS
        // 첫 prepare의 QUEUED/null 조건과 별개로, 이전 시도가 여전히 RETRY_WAIT의 소유자일 때만 다음 번호를 붙인다.
        if (dsl
                .update(t)
                .set(t.CURRENT_ATTEMPT_ID, id)
                .set(t.STATUS, "QUEUED")
                .where(t.ID.eq(identity.targetId))
                .and(t.STATUS.eq("RETRY_WAIT"))
                .and(t.CURRENT_ATTEMPT_ID.eq(previous.attemptId))
                .execute() != 1
        ) {
            invalid()
        }
        return id
    }

    override fun findTarget(targetId: Long) = target(targetId, lock = false)

    override fun lockTarget(targetId: Long) = target(targetId, lock = true)

    /** 불변 요청 계획은 읽기만 하고 target만 잠가 group→target 순서를 유지한다. */
    private fun target(
        targetId: Long,
        lock: Boolean,
    ): NaraRangeAttemptTargetState? {
        val t = NARA_RANGE_COLLECTION_TARGETS
        val query = dsl.selectFrom(t).where(t.ID.eq(targetId))
        val row = if (lock) query.forUpdate().fetchOne() else query.fetchOne()
        if (row == null) return null
        val r = NARA_RANGE_COLLECTION_REQUESTS
        val request =
            dsl
                .select(r.PAGE_SIZE, r.WINDOW_START, r.WINDOW_END_EXCLUSIVE, r.STATUS, r.COLLECTION_PROFILE)
                .from(r)
                .where(r.ID.eq(row.requestId))
                .fetchOne() ?: invalid()
        val g = NARA_RANGE_COLLECTION_TARGET_GROUPS
        val rows =
            dsl
                .selectFrom(g)
                .where(g.TARGET_ID.eq(targetId))
                .orderBy(g.SOURCE_OPERATION, g.QUERY_TYPE)
                .limit(7)
                .fetch()
        if (rows.size !in 1..6) invalid()
        val groups = rows.map { group(it.sourceOperation, it.queryType) }.toSet()
        if (groups.size != rows.size || rows.any { it.reservationStatus !in setOf("HELD", "NEEDS_REVIEW", "RELEASED") }) invalid()
        val i = NARA_RANGE_COLLECTION_REQUEST_INTERVALS
        val selected =
            dsl
                .select(i.SOURCE_OPERATION, i.QUERY_TYPE)
                .from(i)
                .where(i.REQUEST_ID.eq(row.requestId))
                .and(i.KIND.eq("SELECTED"))
                .limit(7)
                .fetch()
        val selectedGroups = selected.map { group(it[i.SOURCE_OPERATION], it[i.QUERY_TYPE]) }.toSet()
        if (selected.size !in 1..6 ||
            selectedGroups.size != selected.size ||
            !selectedGroups.containsAll(groups) ||
            row.windowStart!!.isBefore(request[r.WINDOW_START]) ||
            row.windowEndExclusive!!.isAfter(request[r.WINDOW_END_EXCLUSIVE])
        ) {
            invalid()
        }
        val plan =
            stored {
                NaraCollectionCoveragePlan(
                    1,
                    row.windowStart!!.toInstant(),
                    row.windowEndExclusive!!.toInstant(),
                    request[r.PAGE_SIZE]!!,
                    groups,
                )
            }
        // target은 원선택 안에서 서울 날짜별로 나눈 실행 단위다. 일반 strict run의 31일 허용과 구별한다.
        val seoul = ZoneId.of("Asia/Seoul")
        if (plan.windowStart.atZone(seoul).toLocalDate() !=
            plan.windowEndExclusive
                .minusNanos(1)
                .atZone(seoul)
                .toLocalDate()
        ) {
            invalid()
        }
        return NaraRangeAttemptTargetState(
            NaraRangeAttemptTargetIdentity(
                row.requestId!!,
                targetId,
                plan,
                row.queueDeadlineAt!!.toInstant(),
                stored { NaraRangeCollectionProfile.valueOf(request[r.COLLECTION_PROFILE]!!) },
            ),
            stored { NaraRangeTargetStatus.valueOf(row.status!!) },
            row.currentAttemptId,
            rows.all { it.reservationStatus == "HELD" },
            stored { NaraRangeRequestStatus.valueOf(request[r.STATUS]!!) } == NaraRangeRequestStatus.ACCEPTED,
        )
    }

    override fun lockAttempt(
        attemptId: Long,
        expectedTargetId: Long?,
    ): NaraRangeAttemptBinding? = attempt(attemptId, expectedTargetId, lock = true)

    override fun findAttempt(attemptId: Long): NaraRangeAttemptBinding? = attempt(attemptId, null, lock = false)

    /** 조회와 쓰기가 같은 저장 무결성 검사를 사용하되 읽기 전용 경계에서는 row 잠금을 전혀 취하지 않는다. */
    private fun attempt(
        attemptId: Long,
        expectedTargetId: Long?,
        lock: Boolean,
    ): NaraRangeAttemptBinding? {
        val a = NARA_RANGE_COLLECTION_ATTEMPTS
        val query =
            dsl
                .selectFrom(a)
                .where(a.ID.eq(attemptId))
                .and(expectedTargetId?.let { a.TARGET_ID.eq(it) } ?: DSL.noCondition())
        val row = (if (lock) query.forUpdate().fetchOne() else query.fetchOne()) ?: return null
        val g = NARA_RANGE_COLLECTION_ATTEMPT_GROUPS
        val rows =
            dsl
                .selectFrom(g)
                .where(g.ATTEMPT_ID.eq(attemptId))
                .orderBy(g.SOURCE_OPERATION, g.QUERY_TYPE)
                .limit(7)
                .fetch()
        if (rows.size !in 1..6 || rows.any { it.targetId != row.targetId }) invalid()
        val status = stored { NaraRangeAttemptStatus.valueOf(row.status!!) }
        val watermarks = rows.associate { group(it.sourceOperation, it.queryType) to it.claimResetWatermark }
        if (watermarks.size != rows.size) invalid()
        val tg = NARA_RANGE_COLLECTION_TARGET_GROUPS
        val targetGroups =
            dsl
                .select(tg.SOURCE_OPERATION, tg.QUERY_TYPE)
                .from(tg)
                .where(tg.TARGET_ID.eq(row.targetId))
                .limit(7)
                .fetch()
        if (targetGroups.size !in 1..6 ||
            watermarks.keys != targetGroups.map { group(it[tg.SOURCE_OPERATION], it[tg.QUERY_TYPE]) }.toSet()
        ) {
            invalid()
        }
        val claim =
            if (status == NaraRangeAttemptStatus.PREPARED) {
                if (row.collectionRunId != null ||
                    row.claimKey != null ||
                    row.claimGeneration != null ||
                    row.claimedAt != null ||
                    row.leaseExpiresAt != null ||
                    row.processingDeadlineAt != null ||
                    watermarks.values.any { it != null }
                ) {
                    invalid()
                }
                null
            } else {
                val claimedAt = row.claimedAt?.toInstant() ?: invalid()
                val lease = row.leaseExpiresAt?.toInstant() ?: invalid()
                val deadline = row.processingDeadlineAt?.toInstant() ?: invalid()
                if (claimedAt < row.preparedAt!!.toInstant() ||
                    claimedAt >= lease ||
                    lease > deadline ||
                    watermarks.values.any { it == null || it < 0 }
                ) {
                    invalid()
                }
                NaraRangeClaimBinding(
                    row.claimKey ?: invalid(),
                    row.claimGeneration?.takeIf { it > 0 } ?: invalid(),
                    row.collectionRunId ?: invalid(),
                    claimedAt,
                    lease,
                    deadline,
                    watermarks.mapValues { it.value!! },
                )
            }
        val renewal =
            if (claim == null) {
                if (row.currentLeaseExpiresAt != null ||
                    row.renewalSequence != 0L ||
                    row.lastRenewalKey != null ||
                    row.lastRenewedAt != null
                ) {
                    invalid()
                }
                null
            } else {
                val lease = row.currentLeaseExpiresAt?.toInstant() ?: invalid()
                val sequence = row.renewalSequence ?: invalid()
                if (lease < claim.leaseExpiresAt || lease > claim.processingDeadlineAt || sequence < 0) invalid()
                if (sequence == 0L) {
                    if (lease != claim.leaseExpiresAt || row.lastRenewalKey != null || row.lastRenewedAt != null) invalid()
                } else if (row.lastRenewalKey == null ||
                    row.lastRenewedAt == null ||
                    row.lastRenewedAt!!.toInstant() < claim.claimedAt ||
                    row.lastRenewedAt!!.toInstant() >= lease
                ) {
                    invalid()
                }
                NaraRangeLeaseRenewalState(lease, sequence, row.lastRenewalKey, row.lastRenewedAt?.toInstant())
            }
        return NaraRangeAttemptBinding(
            attemptId,
            NaraRangeAttemptTargetIdentity(
                row.requestId!!,
                row.targetId!!,
                stored {
                    NaraCollectionCoveragePlan(
                        1,
                        row.windowStart!!.toInstant(),
                        row.windowEndExclusive!!.toInstant(),
                        row.pageSize!!,
                        watermarks.keys,
                    )
                },
                row.queueDeadlineAt!!.toInstant(),
                stored { NaraRangeCollectionProfile.valueOf(row.collectionProfile!!) },
            ),
            row.attemptNumber!!,
            row.dagRunId!!,
            row.collectionRunKey!!,
            row.preparedAt!!.toInstant(),
            status,
            claim,
            renewal,
        )
    }

    override fun insertPrepared(command: NaraRangeAttemptPrepareSaveCommand): Long {
        val a = NARA_RANGE_COLLECTION_ATTEMPTS
        val identity = command.identity
        val plan = identity.coveragePlan
        val id =
            dsl
                .insertInto(a)
                .set(a.TARGET_ID, identity.targetId)
                .set(a.REQUEST_ID, identity.requestId)
                .set(a.WINDOW_START, plan.windowStart.atOffset(ZoneOffset.UTC))
                .set(a.WINDOW_END_EXCLUSIVE, plan.windowEndExclusive.atOffset(ZoneOffset.UTC))
                .set(a.PAGE_SIZE, plan.pageSize)
                .set(a.QUEUE_DEADLINE_AT, identity.queueDeadlineAt.atOffset(ZoneOffset.UTC))
                .set(a.ATTEMPT_NUMBER, 1)
                .set(a.COLLECTION_PROFILE, identity.collectionProfile.name)
                .set(a.PREPARED_AT, command.preparedAt.atOffset(ZoneOffset.UTC))
                .set(a.STATUS, "PREPARED")
                .returning(a.ID)
                .fetchOne()
                ?.id ?: invalid()
        val g = NARA_RANGE_COLLECTION_ATTEMPT_GROUPS
        dsl
            .batch(
                plan.expectedGroups.map {
                    dsl
                        .insertInto(g)
                        .set(g.ATTEMPT_ID, id)
                        .set(g.TARGET_ID, identity.targetId)
                        .set(g.SOURCE_OPERATION, it.sourceOperation.name)
                        .set(g.QUERY_TYPE, it.queryType.name)
                },
            ).execute()
        val t = NARA_RANGE_COLLECTION_TARGETS
        if (dsl
                .update(t)
                .set(t.CURRENT_ATTEMPT_ID, id)
                .where(t.ID.eq(identity.targetId))
                .and(t.STATUS.eq("QUEUED"))
                .and(t.CURRENT_ATTEMPT_ID.isNull)
                .execute() != 1
        ) {
            invalid()
        }
        return id
    }

    override fun policyWatermarks(groups: Set<NaraCollectionCoverageGroup>): Map<NaraCollectionCoverageGroup, Long> {
        val g = NARA_RANGE_COLLECTION_GROUP_GUARDS
        val rows =
            dsl
                .selectFrom(g)
                .where(
                    DSL.or(
                        groups.map {
                            g.SOURCE_OPERATION.eq(it.sourceOperation.name).and(g.QUERY_TYPE.eq(it.queryType.name))
                        },
                    ),
                ).limit(7)
                .fetch()
        val result = rows.associate { group(it.sourceOperation, it.queryType) to (it.policySequence ?: invalid()) }
        if (result.keys != groups || result.values.any { it < 0 }) invalid()
        return result
    }

    override fun requireUnusedRunKey(collectionRunKey: String) {
        val r = NARA_COLLECTION_RUNS
        if (dsl.fetchExists(dsl.selectOne().from(r).where(r.COLLECTION_RUN_KEY.eq(collectionRunKey)))) invalid()
    }

    override fun bindFirstClaim(command: NaraRangeAttemptBindSaveCommand) {
        val a = NARA_RANGE_COLLECTION_ATTEMPTS
        if (dsl
                .update(a)
                .set(a.STATUS, "CLAIMED")
                .set(a.CLAIM_KEY, command.claimKey)
                .set(a.CLAIM_GENERATION, 1L)
                .set(a.COLLECTION_RUN_ID, command.runId)
                .set(a.CLAIMED_AT, command.claimedAt.atOffset(ZoneOffset.UTC))
                .set(a.LEASE_EXPIRES_AT, command.leaseExpiresAt.atOffset(ZoneOffset.UTC))
                .set(a.CURRENT_LEASE_EXPIRES_AT, command.leaseExpiresAt.atOffset(ZoneOffset.UTC))
                .set(a.RENEWAL_SEQUENCE, 0L)
                .set(a.PROCESSING_DEADLINE_AT, command.processingDeadlineAt.atOffset(ZoneOffset.UTC))
                .where(a.ID.eq(command.attemptId))
                .and(a.TARGET_ID.eq(command.targetId))
                .and(a.STATUS.eq("PREPARED"))
                .and(a.COLLECTION_RUN_ID.isNull)
                .execute() != 1
        ) {
            invalid()
        }
        val g = NARA_RANGE_COLLECTION_ATTEMPT_GROUPS
        val updates =
            dsl
                .batch(
                    command.resetWatermarks.map { (group, sequence) ->
                        dsl
                            .update(g)
                            .set(g.CLAIM_RESET_WATERMARK, sequence)
                            .where(g.ATTEMPT_ID.eq(command.attemptId))
                            .and(g.TARGET_ID.eq(command.targetId))
                            .and(g.SOURCE_OPERATION.eq(group.sourceOperation.name))
                            .and(g.QUERY_TYPE.eq(group.queryType.name))
                            .and(g.CLAIM_RESET_WATERMARK.isNull)
                    },
                ).execute()
        if (updates.size != command.resetWatermarks.size || updates.any { it != 1 }) invalid()
        val t = NARA_RANGE_COLLECTION_TARGETS
        if (dsl
                .update(t)
                .set(t.STATUS, "RUNNING")
                .where(t.ID.eq(command.targetId))
                .and(t.STATUS.eq("QUEUED"))
                .and(t.CURRENT_ATTEMPT_ID.eq(command.attemptId))
                .execute() != 1
        ) {
            invalid()
        }
    }

    override fun hasResetAfterClaim(binding: NaraRangeAttemptBinding): Boolean = hasResetAfterClaim(binding, emptySet())

    override fun hasResetAfterClaim(
        binding: NaraRangeAttemptBinding,
        ownVerifiedGroups: Set<NaraCollectionCoverageGroup>,
    ): Boolean {
        val claim = binding.claim ?: invalid()
        val plan = binding.targetIdentity.coveragePlan
        val e = NARA_RANGE_COLLECTION_POLICY_EVENTS
        val groups =
            DSL.or(
                claim.resetWatermarks.map { (group, sequence) ->
                    e.SOURCE_OPERATION
                        .eq(group.sourceOperation.name)
                        .and(e.QUERY_TYPE.eq(group.queryType.name))
                        .and(e.POLICY_SEQUENCE.gt(sequence))
                },
            )
        val ownSuccessGroups =
            DSL.or(
                ownVerifiedGroups.map { group ->
                    e.SOURCE_OPERATION.eq(group.sourceOperation.name).and(e.QUERY_TYPE.eq(group.queryType.name))
                },
            )
        val ownSuccess =
            e.ATTEMPT_ID
                .eq(binding.attemptId)
                .and(e.EVENT_TYPE.eq("VERIFIED_SUCCESS"))
                .and(ownSuccessGroups)
        return dsl.fetchExists(
            dsl
                .selectOne()
                .from(e)
                .where(groups)
                .and(e.EVENT_TYPE.`in`("VERIFIED_SUCCESS", "ADMIN_RESUMED"))
                .and(DSL.not(ownSuccess))
                .and(e.WINDOW_START.lt(plan.windowEndExclusive.atOffset(ZoneOffset.UTC)))
                .and(e.WINDOW_END_EXCLUSIVE.gt(plan.windowStart.atOffset(ZoneOffset.UTC))),
        )
    }

    override fun hasReservationState(
        binding: NaraRangeAttemptBinding,
        status: NaraRangeReservationStatus,
    ): Boolean {
        val g = NARA_RANGE_COLLECTION_TARGET_GROUPS
        val rows =
            dsl
                .select(g.SOURCE_OPERATION, g.QUERY_TYPE, g.RESERVATION_STATUS)
                .from(g)
                .where(g.TARGET_ID.eq(binding.targetId))
                .limit(7)
                .fetch()
        val expected = binding.targetIdentity.coveragePlan.expectedGroups
        return rows.size == expected.size &&
            rows.all { row ->
                row[g.RESERVATION_STATUS] == status.name &&
                    expected.any {
                        row[g.SOURCE_OPERATION] == it.sourceOperation.name && row[g.QUERY_TYPE] == it.queryType.name
                    }
            }
    }

    override fun renewLease(command: NaraRangeLeaseRenewSaveCommand) {
        val a = NARA_RANGE_COLLECTION_ATTEMPTS
        val changed =
            dsl
                .update(a)
                .set(a.CURRENT_LEASE_EXPIRES_AT, command.leaseExpiresAt.atOffset(ZoneOffset.UTC))
                .set(a.RENEWAL_SEQUENCE, command.renewalSequence)
                .set(a.LAST_RENEWAL_KEY, command.renewalKey)
                .set(a.LAST_RENEWED_AT, command.renewedAt.atOffset(ZoneOffset.UTC))
                .where(a.ID.eq(command.attemptId))
                .and(a.STATUS.eq("CLAIMED"))
                .and(a.CLAIM_KEY.eq(command.claimKey))
                .and(a.CLAIM_GENERATION.eq(command.generation))
                .and(a.RENEWAL_SEQUENCE.eq(command.expectedSequence))
                .and(a.CURRENT_LEASE_EXPIRES_AT.eq(command.expectedLeaseExpiresAt.atOffset(ZoneOffset.UTC)))
                .and(a.CURRENT_LEASE_EXPIRES_AT.gt(command.renewedAt.atOffset(ZoneOffset.UTC)))
                .and(a.PROCESSING_DEADLINE_AT.gt(command.renewedAt.atOffset(ZoneOffset.UTC)))
                .and(a.PROCESSING_DEADLINE_AT.ge(command.leaseExpiresAt.atOffset(ZoneOffset.UTC)))
                .execute()
        if (changed != 1) throw MateException(NaraRangeCollectionErrorCode.RENEWAL_CONFLICT)
    }

    /** 저장된 지원 목록 그룹만 허용하며 enum 예외를 원문 없는 무결성 오류로 바꾼다. */
    private fun group(
        source: String?,
        query: String?,
    ): NaraCollectionCoverageGroup =
        stored {
            NaraCollectionCoverageGroup(NaraSourceOperation.valueOf(source!!), NaraBidNoticeQueryType.valueOf(query!!)).also {
                require(it.queryType in setOf(NaraBidNoticeQueryType.REGISTERED_AT, NaraBidNoticeQueryType.CHANGED_AT))
            }
        }

    /** SQL로 읽은 enum·계획의 손상은 입력 오류나 내부 예외가 아닌 NRC010으로 닫는다. */
    private inline fun <T> stored(read: () -> T): T =
        try {
            read()
        } catch (_: IllegalArgumentException) {
            invalid()
        } catch (_: NullPointerException) {
            invalid()
        }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
