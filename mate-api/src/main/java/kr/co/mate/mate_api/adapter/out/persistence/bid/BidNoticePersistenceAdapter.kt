package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeBusinessTypeConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticePersistencePort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeReannouncementHistoryConflictException
import kr.co.mate.mate_api.application.port.out.bid.notice.command.BidNoticeUpsertCommand
import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeUpsertResult
import kr.co.mate.mate_api.domain.bid.entity.BidNotice
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeAmountMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeEligibilityMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeJointSupplyMetadata
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeProcedureMetadata
import kr.co.mate.mate_api.domain.bid.entity.ContractMethodDetailSnapshot
import kr.co.mate.mate_api.domain.bid.entity.RegionalMandatoryJointContractRule
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueCalculationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.common.vo.Money
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_A_VALUES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Query
import org.jooq.impl.DSL
import org.jooq.impl.DSL.row
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.OffsetDateTime

/** 공고 본문, 기초금액 기본 상태, 사용자 공개에 필요한 수집 확인 기록을 한 작업 단위로 저장한다. */
@Repository
class BidNoticePersistenceAdapter internal constructor(
    private val dsl: DSLContext,
    private val clock: Clock,
    private val userPublicationStore: BidNoticeUserPublicationStore,
) : BidNoticePersistencePort {
    override fun findByBidNtceNoAndBidNtceOrd(
        bidNtceNo: String,
        bidNtceOrd: String,
    ): BidNotice? =
        dsl
            .selectFrom(BID_NOTICES)
            .where(activeCondition())
            .and(BID_NOTICES.BID_NTCE_NO.eq(bidNtceNo))
            .and(BID_NOTICES.BID_NTCE_ORD.eq(bidNtceOrd))
            .fetchOne { it.toDomain() }

    override fun findByBidNtceNoIn(bidNtceNos: List<String>): List<BidNotice> {
        if (bidNtceNos.isEmpty()) return emptyList()

        return dsl
            .selectFrom(BID_NOTICES)
            .where(activeCondition())
            .and(BID_NOTICES.BID_NTCE_NO.`in`(bidNtceNos))
            .fetch { it.toDomain() }
    }

    override fun findByBidNtceNoInAndBidNtceOrdIn(
        bidNtceNos: List<String>,
        bidNtceOrds: List<String>,
    ): List<BidNotice> {
        if (bidNtceNos.isEmpty() || bidNtceOrds.isEmpty()) return emptyList()

        return dsl
            .selectFrom(BID_NOTICES)
            .where(activeCondition())
            .and(BID_NOTICES.BID_NTCE_NO.`in`(bidNtceNos))
            .and(BID_NOTICES.BID_NTCE_ORD.`in`(bidNtceOrds))
            .fetch { it.toDomain() }
    }

    /** 이미 저장된 공고를 잠근 뒤 갱신 여부를 판단하도록, 신규 저장과 기존 공고 갱신을 같은 트랜잭션으로 묶는다. */
    @Transactional
    override fun upsertAll(commands: List<BidNoticeUpsertCommand>): BidNoticeUpsertResult {
        if (commands.isEmpty()) return BidNoticeUpsertResult.EMPTY
        if (commands.map { it.key }.distinct().size != commands.size) {
            persistenceError("공고 저장 command에 중복 key가 있습니다.")
        }

        val uniqueCommands = commands.sortedWith(compareBy({ it.bidNtceNo }, { it.bidNtceOrd }))
        uniqueCommands.forEach { it.validateDetailProvenance() }
        val savedAt = OffsetDateTime.now(clock)
        val insertResults = executeExactBatch(uniqueCommands.map { it.toInsertQuery(savedAt) }, "공고 insert")
        val conflictedCommands =
            uniqueCommands.zip(insertResults.toList()).mapNotNull { (command, affectedRowCount) ->
                command.takeIf { affectedRowCount == 0 }
            }
        val existingReannouncementHistory = lockAndReadExistingHistory(conflictedCommands)
        // 충돌한 모든 공고를 잠근 뒤 현재 마감의 적용 시작을 확정해 잠금 대기 전 시각으로 소급하지 않는다.
        val deadlineChangedAt = OffsetDateTime.now(clock)
        val effectiveUpdateCommands =
            conflictedCommands.map { command ->
                val existing = existingReannouncementHistory[command.key] ?: return@map command
                command.copy(
                    isReannouncement = command.isReannouncement || existing.isReannouncement,
                    previousBidNoticeNo = command.previousBidNoticeNo ?: existing.previousBidNoticeNo,
                )
            }
        val updateResults = executeExactBatch(effectiveUpdateCommands.map { it.toUpdateQuery(savedAt, deadlineChangedAt) }, "공고 update")

        // 본문 미갱신 행의 상세만 보완한다. 기존 행 잠금과 transaction 안에서 WHERE를 다시 확인한다.
        val detailOnlyCommands =
            effectiveUpdateCommands.zip(updateResults.toList()).mapNotNull { (command, count) ->
                command.takeIf { count == 0 && command.contractMethodDetailSourcePayloadId != null }
            }
        executeExactBatch(detailOnlyCommands.map { it.toDetailCompletionQuery() }, "공고 상세 보완")

        initializeDefaultStates(uniqueCommands)

        val insertedCount = insertResults.count { it == 1 }
        val updatedCount = updateResults.count { it == 1 }
        val unchangedCount = conflictedCommands.size - updatedCount
        val insertedKeys =
            uniqueCommands
                .zip(insertResults.toList())
                .mapNotNull { (command, affectedRowCount) -> command.key.takeIf { affectedRowCount == 1 } }
        val updatedKeys =
            conflictedCommands
                .zip(updateResults.toList())
                .mapNotNull { (command, affectedRowCount) -> command.key.takeIf { affectedRowCount == 1 } }

        return BidNoticeUpsertResult(
            insertedCount = insertedCount,
            updatedCount = updatedCount,
            unchangedCount = unchangedCount,
            activeNoticeKeys = findActiveKeys(uniqueCommands),
            appliedNoticeKeys = (insertedKeys + updatedKeys).toSet(),
        )
    }

    /** 원문 상세가 있으면 출처·기본 방법을 함께 요구하여 provenance 없는 신규 쓰기를 차단한다. */
    private fun BidNoticeUpsertCommand.validateDetailProvenance() {
        if (contractMethodGrade == null && contractMethodRaw == null && contractMethodDetailSourcePayloadId == null) return
        if (contractMethodRaw == null || contractMethodDetailSourcePayloadId == null || contractMethod == null) {
            persistenceError("계약방법 상세의 원문 또는 출처가 없습니다.")
        }
    }

    /**
     * 잠긴 행에 같은 버전·방법의 상세만 보완하는 UPDATE다. 현재 상세가 이미 있으면 첫 관측을 보존한다.
     * DB timestamp(6) 정밀도로 비교하며 본문/updated_at/알림 기준과 적용 key에는 영향을 주지 않는다.
     */
    private fun BidNoticeUpsertCommand.toDetailCompletionQuery(): Query =
        dsl
            .update(BID_NOTICES)
            .set(BID_NOTICES.CONTRACT_METHOD_GRADE, DSL.`val`(contractMethodGrade).cast(SQLDataType.SMALLINT))
            .set(BID_NOTICES.CONTRACT_METHOD_RAW, contractMethodRaw)
            .set(BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_VERSION_AT, sourceVersionAt)
            .set(BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_PAYLOAD_ID, contractMethodDetailSourcePayloadId)
            .set(BID_NOTICES.CONTRACT_METHOD_DETAIL_METHOD, contractMethod?.name)
            .where(BID_NOTICES.BID_NTCE_NO.eq(bidNtceNo))
            .and(BID_NOTICES.BID_NTCE_ORD.eq(bidNtceOrd))
            .and(activeCondition())
            .and(BID_NOTICES.BID_TYPE.eq(bidType.name))
            .and(BID_NOTICES.SOURCE_VERSION_AT.eq(DSL.`val`(sourceVersionAt).cast(SQLDataType.TIMESTAMPWITHTIMEZONE(6))))
            .and(BID_NOTICES.CONTRACT_METHOD.isNotDistinctFrom(contractMethod?.name))
            .and(
                BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_VERSION_AT.isNull
                    .or(BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_VERSION_AT.ne(BID_NOTICES.SOURCE_VERSION_AT)),
            )

    private fun executeExactBatch(
        queries: List<Query>,
        operation: String,
    ): IntArray {
        if (queries.isEmpty()) return IntArray(0)
        val results = dsl.batch(queries).execute()
        if (results.any { it != 0 && it != 1 }) {
            persistenceError("$operation 결과의 영향 행 수를 해석할 수 없습니다. results=${results.contentToString()}")
        }
        return results
    }

    /**
     * 이미 저장된 공고를 공고번호·차수 순서로 잠근 뒤, 연결된 이전 공고의 실제 번호를 한 번에 조회한다.
     * 연결이 없는 행도 잠글 수 있도록 이전 공고 조회는 외부 조인 대신 별도 일괄 조회로 처리한다.
     */
    private fun lockAndReadExistingHistory(
        commands: List<BidNoticeUpsertCommand>,
    ): Map<BidNoticeSourceKey, ExistingReannouncementHistory> {
        if (commands.isEmpty()) return emptyMap()

        val commandsByKey = commands.associateBy(BidNoticeUpsertCommand::key)
        val noticeKeys = commands.map { row(it.bidNtceNo, it.bidNtceOrd) }
        val lockedNotices =
            dsl
                .select(
                    BID_NOTICES.BID_NTCE_NO,
                    BID_NOTICES.BID_NTCE_ORD,
                    BID_NOTICES.BID_TYPE,
                    BID_NOTICES.SOURCE_VERSION_AT,
                    BID_NOTICES.IS_REANNOUNCEMENT,
                    BID_NOTICES.PREVIOUS_BID_NOTICE_NO,
                    BID_NOTICES.PREVIOUS_BID_NOTICE_ID,
                    BID_NOTICES.DELETED_AT,
                ).from(BID_NOTICES)
                .where(row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(noticeKeys))
                .orderBy(BID_NOTICES.BID_NTCE_NO.asc(), BID_NOTICES.BID_NTCE_ORD.asc())
                .forUpdate()
                .fetch()

        if (lockedNotices.size != commands.size) {
            persistenceError(
                "INSERT 충돌 공고를 모두 잠글 수 없습니다. " +
                    "targetCount=${commands.size}, lockedCount=${lockedNotices.size}",
            )
        }

        val previousBidNoticeIds = lockedNotices.mapNotNull { it[BID_NOTICES.PREVIOUS_BID_NOTICE_ID] }.toSet()
        val previousBidNoticeNosById =
            if (previousBidNoticeIds.isEmpty()) {
                emptyMap()
            } else {
                dsl
                    .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO)
                    .from(BID_NOTICES)
                    .where(BID_NOTICES.ID.`in`(previousBidNoticeIds))
                    .fetchMap(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO)
            }
        if (previousBidNoticeNosById.size != previousBidNoticeIds.size) {
            persistenceError(
                "연결된 이전 공고를 모두 찾을 수 없습니다. " +
                    "requestedIds=$previousBidNoticeIds, resolvedIds=${previousBidNoticeNosById.keys}",
            )
        }

        return lockedNotices
            .mapNotNull { notice ->
                if (notice[BID_NOTICES.DELETED_AT] != null) return@mapNotNull null

                val key =
                    BidNoticeSourceKey(
                        bidNtceNo = required(notice[BID_NOTICES.BID_NTCE_NO], "잠근 공고번호가 없습니다."),
                        bidNtceOrd = required(notice[BID_NOTICES.BID_NTCE_ORD], "잠근 공고차수가 없습니다."),
                    )
                val incoming = commandsByKey[key] ?: persistenceError("잠근 공고에 대응하는 저장 command가 없습니다. key=$key")
                val persistedBusinessType = required(notice[BID_NOTICES.BID_TYPE], "잠근 공고 업무 유형이 없습니다.")
                if (persistedBusinessType != incoming.bidType.name) {
                    throw BidNoticeBusinessTypeConflictException(
                        "같은 공고 key의 업무 유형을 변경할 수 없습니다. " +
                            "key=$key, persistedBusinessType=$persistedBusinessType, incomingBusinessType=${incoming.bidType}",
                    )
                }
                val previousBidNoticeId = notice[BID_NOTICES.PREVIOUS_BID_NOTICE_ID]
                // 갱신 SQL과 같은 시각 조건을 잠근 행에 적용해, 실제로 저장될 원문만 이력 모순을 검사한다.
                val persistedSourceVersionAt = notice[BID_NOTICES.SOURCE_VERSION_AT]
                val isUpdateEligible = persistedSourceVersionAt == null || persistedSourceVersionAt.isBefore(incoming.sourceVersionAt)
                if (isUpdateEligible && previousBidNoticeId != null && incoming.previousBidNoticeNo != null) {
                    val linkedPreviousBidNoticeNo =
                        previousBidNoticeNosById[previousBidNoticeId]
                            ?: persistenceError("연결된 이전 공고를 찾을 수 없습니다. previousBidNoticeId=$previousBidNoticeId")
                    if (incoming.previousBidNoticeNo != linkedPreviousBidNoticeNo) {
                        throw BidNoticeReannouncementHistoryConflictException(
                            "이미 연결된 재공고의 이전 공고번호를 변경할 수 없습니다. " +
                                "key=$key, linkedPreviousBidNoticeNo=$linkedPreviousBidNoticeNo, " +
                                "incomingPreviousBidNoticeNo=${incoming.previousBidNoticeNo}",
                        )
                    }
                }
                key to
                    ExistingReannouncementHistory(
                        isReannouncement = notice[BID_NOTICES.IS_REANNOUNCEMENT] == true,
                        previousBidNoticeNo = notice[BID_NOTICES.PREVIOUS_BID_NOTICE_NO],
                        previousBidNoticeId = previousBidNoticeId,
                    )
            }.toMap()
    }

    /**
     * 방금 저장한 활성 공고를 공고번호와 차수로 다시 찾아 기초금액·A값의 기본 상태와 업무 유형별 필수 수집 기록을 함께 만든다.
     * 같은 공고를 다시 수집해도 최초 시도 시각과 이미 확정된 사용자 공개 상태는 초기화하지 않는다.
     */
    private fun initializeDefaultStates(commands: List<BidNoticeUpsertCommand>) {
        val noticeKeys = commands.map { row(it.bidNtceNo, it.bidNtceOrd) }
        val notices =
            dsl
                .select(BID_NOTICES.ID, BID_NOTICES.BID_TYPE, BID_NOTICES.CREATED_AT)
                .from(BID_NOTICES)
                .where(activeCondition())
                .and(row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(noticeKeys))
                .fetch()

        val baseAmountQueries =
            notices.map { notice ->
                val noticeId = required(notice[BID_NOTICES.ID], "기본 상태를 생성할 공고 ID가 없습니다.")
                val noticeSavedAt = required(notice[BID_NOTICES.CREATED_AT], "기본 상태를 생성할 공고 저장 시각이 없습니다.")

                dsl
                    .insertInto(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES)
                    .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID, noticeId)
                    .set(
                        BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.PUBLICATION_STATUS,
                        BidNoticeBaseAmountPublicationStatus.UNCHECKED.name,
                    ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.LAST_CHECKED_AT, null as OffsetDateTime?)
                    .set(
                        BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.NEXT_CHECK_AT,
                        noticeSavedAt,
                    ).set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.CREATED_AT, noticeSavedAt)
                    .set(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.UPDATED_AT, noticeSavedAt)
                    .onConflict(BID_NOTICE_BASE_AMOUNT_COLLECTION_STATES.BID_NOTICE_ID)
                    .doNothing()
            }
        val aValueQueries =
            notices.map { notice ->
                val noticeId = required(notice[BID_NOTICES.ID], "기본 상태를 생성할 공고 ID가 없습니다.")
                val businessType = required(notice[BID_NOTICES.BID_TYPE], "기본 상태를 생성할 공고 업무 유형이 없습니다.").toBidType()
                val noticeSavedAt = required(notice[BID_NOTICES.CREATED_AT], "기본 상태를 생성할 공고 저장 시각이 없습니다.")
                val acquisitionStatus =
                    if (businessType == BidType.CONSTRUCTION) {
                        BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT
                    } else {
                        BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE
                    }

                dsl
                    .insertInto(BID_NOTICE_A_VALUES)
                    .set(BID_NOTICE_A_VALUES.BID_NOTICE_ID, noticeId)
                    .set(
                        BID_NOTICE_A_VALUES.ACQUISITION_STATUS,
                        acquisitionStatus.name,
                    ).set(
                        BID_NOTICE_A_VALUES.IS_APPLICABLE,
                        false.takeIf { businessType != BidType.CONSTRUCTION },
                    ).set(
                        BID_NOTICE_A_VALUES.CALCULATION_STATUS,
                        BidNoticeAValueCalculationStatus.NOT_REQUESTED.name,
                    ).set(BID_NOTICE_A_VALUES.LAST_CHECKED_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_A_VALUES.NEXT_CHECK_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_A_VALUES.CREATED_AT, noticeSavedAt)
                    .set(BID_NOTICE_A_VALUES.UPDATED_AT, noticeSavedAt)
                    .onConflict(BID_NOTICE_A_VALUES.BID_NOTICE_ID)
                    .doNothing()
            }

        if (baseAmountQueries.isNotEmpty()) dsl.batch(baseAmountQueries).execute()
        if (aValueQueries.isNotEmpty()) dsl.batch(aValueQueries).execute()
        userPublicationStore.ensureRequirements(
            notices.map { notice ->
                BidNoticePublicationChecklistSeed(
                    bidNoticeId = required(notice[BID_NOTICES.ID], "공개 확인 항목을 생성할 공고 ID가 없습니다."),
                    bidType = required(notice[BID_NOTICES.BID_TYPE], "공개 checklist를 생성할 공고 업무 유형이 없습니다.").toBidType(),
                    noticeCreatedAt = required(notice[BID_NOTICES.CREATED_AT], "공개 checklist를 생성할 공고 저장 시각이 없습니다."),
                )
            },
        )
    }

    private fun activeCondition() = BID_NOTICES.DELETED_AT.isNull

    private fun findActiveKeys(commands: List<BidNoticeUpsertCommand>): Set<BidNoticeSourceKey> {
        val noticeKeys = commands.map { row(it.bidNtceNo, it.bidNtceOrd) }
        return dsl
            .select(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICES)
            .where(activeCondition())
            .and(row(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD).`in`(noticeKeys))
            .fetch { record ->
                BidNoticeSourceKey(
                    bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "저장된 공고번호가 없습니다."),
                    bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "저장된 공고차수가 없습니다."),
                )
            }.toSet()
    }

    /**
     * 공고 본문과 재공고 이력을 같은 행에 쓰는 INSERT를 만든다.
     * savedAt은 INSERT 실행 전에 Clock에서 읽은 시각이며 생성·수정 시각과 마감 기준 열의 값 바인딩에 사용한다.
     * 마감 기준의 초기화 의미는 [BidNoticePersistencePort.upsertAll] 계약을 따른다.
     * 등급은 DB에서 SMALLINT로 변환해 범위를 벗어난 Int가 축소 변환으로 정상 등급이 되는 것을 막는다.
     * 원문 출처가 있으면 상세 5개를 함께 쓰고, 본문 전용 입력에는 상세 버전·방법을 만들어 넣지 않는다.
     */
    private fun BidNoticeUpsertCommand.toInsertQuery(savedAt: OffsetDateTime): Query =
        dsl
            .insertInto(BID_NOTICES)
            .set(BID_NOTICES.BID_NTCE_NO, bidNtceNo)
            .set(BID_NOTICES.BID_NTCE_ORD, bidNtceOrd)
            .set(BID_NOTICES.SOURCE_VERSION_AT, sourceVersionAt)
            .set(BID_NOTICES.NOTICE_NAME, noticeName)
            .set(BID_NOTICES.NOTICE_PUBLISHED_AT, noticePublishedAt)
            .set(BID_NOTICES.BID_QUALIFICATION_REGISTRATION_DEADLINE_AT, bidQualificationRegistrationDeadlineAt)
            .set(BID_NOTICES.BID_TYPE, bidType.name)
            .set(BID_NOTICES.STATUS, status.name)
            .set(BID_NOTICES.NOTICE_CHANGED_AT, noticeChangedAt)
            .set(BID_NOTICES.CHANGE_REASON, changeReason)
            .set(BID_NOTICES.IS_REANNOUNCEMENT, isReannouncement)
            .set(BID_NOTICES.PREVIOUS_BID_NOTICE_NO, previousBidNoticeNo)
            .set(BID_NOTICES.BID_BEGIN_DATE, bidBeginDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.BID_END_DATE, bidEndDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.OPEN_DATE, openDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.ORDER_AGENCY_NAME, orderAgencyName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_NAME, noticeAgencyOfficerName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_PHONE, noticeAgencyOfficerPhone)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_EMAIL, noticeAgencyOfficerEmail)
            .set(BID_NOTICES.DEMAND_AGENCY_NAME, demandAgencyName)
            .set(BID_NOTICES.DEMAND_AGENCY_OFFICER_EMAIL, demandAgencyOfficerEmail)
            .set(BID_NOTICES.ORDERING_REGION_ID, orderingRegionId)
            .set(BID_NOTICES.ORDERING_REGION_NAME, orderingRegionName)
            .set(BID_NOTICES.BUDGET_AMOUNT, amountMetadata.budgetAmount?.longValue())
            .set(BID_NOTICES.ESTIMATED_PRICE, amountMetadata.estimatedPrice?.longValue())
            .set(BID_NOTICES.VAT_AMOUNT, amountMetadata.vatAmount?.longValue())
            .set(BID_NOTICES.PRICE_DECISION_METHOD_NAME, amountMetadata.priceDecisionMethodName)
            .set(BID_NOTICES.REFERENCE_NUMBER, procedureMetadata.referenceNumber)
            .set(BID_NOTICES.SUCCESSFUL_BID_METHOD_STANDARD, procedureMetadata.successfulBidMethodStandard)
            .set(BID_NOTICES.INTERNATIONAL_BID, procedureMetadata.internationalBid)
            .set(BID_NOTICES.REBID_ALLOWED, procedureMetadata.rebidAllowed)
            .set(BID_NOTICES.BID_SECURITY_CREDITOR_NAME, procedureMetadata.bidSecurityCreditorName)
            .set(BID_NOTICES.CONTRACT_METHOD, contractMethod?.name)
            .set(BID_NOTICES.CONTRACT_METHOD_GRADE, DSL.`val`(contractMethodGrade).cast(SQLDataType.SMALLINT))
            .set(BID_NOTICES.CONTRACT_METHOD_RAW, contractMethodRaw)
            .set(
                BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_VERSION_AT,
                sourceVersionAt.takeIf { contractMethodDetailSourcePayloadId != null },
            ).set(BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_PAYLOAD_ID, contractMethodDetailSourcePayloadId)
            .set(BID_NOTICES.CONTRACT_METHOD_DETAIL_METHOD, contractMethod?.name.takeIf { contractMethodDetailSourcePayloadId != null })
            .set(BID_NOTICES.SUCCESSFUL_BID_METHOD, successfulBidMethod)
            .set(BID_NOTICES.LOWER_BOUND_RATE, lowerBoundRate)
            .set(BID_NOTICES.IS_SITE_EXPLANATION_REQUIRED, isSiteExplanationRequired)
            .set(BID_NOTICES.SITE_EXPLANATION_AT, siteExplanationAt)
            .set(BID_NOTICES.SITE_EXPLANATION_SOURCE_YN, siteExplanationSourceYn)
            .set(BID_NOTICES.SITE_EXPLANATION_OBSERVED, siteExplanationObserved)
            .set(BID_NOTICES.IS_PQ_REQUIRED, isPqRequired)
            .set(BID_NOTICES.PERFORMANCE_COMPETITION, eligibilityMetadata.performanceCompetition)
            .set(BID_NOTICES.MANUFACTURING_RESTRICTION_REQUIRED, eligibilityMetadata.manufacturingRestrictionRequired)
            .set(BID_NOTICES.MUTUAL_MARKET_ENTRY_ALLOWED, eligibilityMetadata.mutualMarketEntryAllowed)
            .set(BID_NOTICES.IS_DETAILED_BID, isDetailedBid)
            .set(BID_NOTICES.BID_METHOD, bidMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_CODE, jointSupplyMetadata.methodCode)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_NAME, jointSupplyMetadata.methodName)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_RECEIPT_METHOD, jointSupplyMetadata.agreementReceiptMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_DEADLINE_AT, jointSupplyMetadata.agreementDeadlineAt.toApplicationOffsetDateTime())
            .set(BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE, jointSupplyMetadata.regionalMandatoryRule?.name)
            .set(BID_NOTICES.NOTICE_URL, noticeUrl)
            .set(BID_NOTICES.CREATED_AT, savedAt)
            .set(BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM, if (bidEndDate == null) null else savedAt)
            .set(BID_NOTICES.UPDATED_AT, savedAt)
            .onConflict(BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .doNothing()

    /**
     * 잠근 기존 이력과 합친 공고 값에 원문 버전 WHERE와 마감 기준 CASE를 적용한 UPDATE를 만든다.
     * savedAt은 충돌 행 잠금 전에 Clock에서 읽어 수정 시각에 쓰는 값이고, deadlineChangedAt은 잠금 후 별도로 읽은 시각이다.
     * 마감 기준 CASE는 SET 절의 나열 순서와 무관하게 변경 전 행 값을 읽는다.
     * 출처 있는 상세의 null 등급도 SET에 포함한다. 본문 전용 입력은 기존 상세를 보존하고 조회에서 현재성을 판단한다.
     */
    private fun BidNoticeUpsertCommand.toUpdateQuery(
        savedAt: OffsetDateTime,
        deadlineChangedAt: OffsetDateTime,
    ): Query =
        dsl
            .update(BID_NOTICES)
            .set(BID_NOTICES.SOURCE_VERSION_AT, sourceVersionAt)
            .set(BID_NOTICES.NOTICE_NAME, noticeName)
            .set(BID_NOTICES.NOTICE_PUBLISHED_AT, noticePublishedAt)
            .set(BID_NOTICES.BID_QUALIFICATION_REGISTRATION_DEADLINE_AT, bidQualificationRegistrationDeadlineAt)
            .set(BID_NOTICES.BID_TYPE, bidType.name)
            .set(BID_NOTICES.STATUS, status.name)
            .set(BID_NOTICES.NOTICE_CHANGED_AT, noticeChangedAt)
            .set(BID_NOTICES.CHANGE_REASON, changeReason)
            .set(BID_NOTICES.IS_REANNOUNCEMENT, isReannouncement)
            .set(BID_NOTICES.PREVIOUS_BID_NOTICE_NO, previousBidNoticeNo)
            .set(BID_NOTICES.BID_BEGIN_DATE, bidBeginDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.BID_END_DATE, bidEndDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.OPEN_DATE, openDate.toApplicationOffsetDateTime())
            .set(BID_NOTICES.ORDER_AGENCY_NAME, orderAgencyName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_NAME, noticeAgencyOfficerName)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_PHONE, noticeAgencyOfficerPhone)
            .set(BID_NOTICES.NOTICE_AGENCY_OFFICER_EMAIL, noticeAgencyOfficerEmail)
            .set(BID_NOTICES.DEMAND_AGENCY_NAME, demandAgencyName)
            .set(BID_NOTICES.DEMAND_AGENCY_OFFICER_EMAIL, demandAgencyOfficerEmail)
            .set(BID_NOTICES.ORDERING_REGION_ID, orderingRegionId)
            .set(BID_NOTICES.ORDERING_REGION_NAME, orderingRegionName)
            .set(BID_NOTICES.BUDGET_AMOUNT, amountMetadata.budgetAmount?.longValue())
            .set(BID_NOTICES.ESTIMATED_PRICE, amountMetadata.estimatedPrice?.longValue())
            .set(BID_NOTICES.VAT_AMOUNT, amountMetadata.vatAmount?.longValue())
            .set(BID_NOTICES.PRICE_DECISION_METHOD_NAME, amountMetadata.priceDecisionMethodName)
            .set(BID_NOTICES.REFERENCE_NUMBER, procedureMetadata.referenceNumber)
            .set(BID_NOTICES.SUCCESSFUL_BID_METHOD_STANDARD, procedureMetadata.successfulBidMethodStandard)
            .set(BID_NOTICES.INTERNATIONAL_BID, procedureMetadata.internationalBid)
            .set(BID_NOTICES.REBID_ALLOWED, procedureMetadata.rebidAllowed)
            .set(BID_NOTICES.BID_SECURITY_CREDITOR_NAME, procedureMetadata.bidSecurityCreditorName)
            .set(BID_NOTICES.CONTRACT_METHOD, contractMethod?.name)
            .apply {
                if (contractMethodDetailSourcePayloadId != null) {
                    set(BID_NOTICES.CONTRACT_METHOD_GRADE, DSL.`val`(contractMethodGrade).cast(SQLDataType.SMALLINT))
                    set(BID_NOTICES.CONTRACT_METHOD_RAW, contractMethodRaw)
                    set(BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_VERSION_AT, sourceVersionAt)
                    set(BID_NOTICES.CONTRACT_METHOD_DETAIL_SOURCE_PAYLOAD_ID, contractMethodDetailSourcePayloadId)
                    set(BID_NOTICES.CONTRACT_METHOD_DETAIL_METHOD, contractMethod?.name)
                }
            }.set(BID_NOTICES.SUCCESSFUL_BID_METHOD, successfulBidMethod)
            .set(BID_NOTICES.LOWER_BOUND_RATE, lowerBoundRate)
            .set(BID_NOTICES.IS_SITE_EXPLANATION_REQUIRED, isSiteExplanationRequired)
            .set(BID_NOTICES.SITE_EXPLANATION_AT, siteExplanationAt)
            .set(BID_NOTICES.SITE_EXPLANATION_SOURCE_YN, siteExplanationSourceYn)
            .set(BID_NOTICES.SITE_EXPLANATION_OBSERVED, siteExplanationObserved)
            .set(BID_NOTICES.IS_PQ_REQUIRED, isPqRequired)
            .set(BID_NOTICES.PERFORMANCE_COMPETITION, eligibilityMetadata.performanceCompetition)
            .set(BID_NOTICES.MANUFACTURING_RESTRICTION_REQUIRED, eligibilityMetadata.manufacturingRestrictionRequired)
            .set(BID_NOTICES.MUTUAL_MARKET_ENTRY_ALLOWED, eligibilityMetadata.mutualMarketEntryAllowed)
            .set(BID_NOTICES.IS_DETAILED_BID, isDetailedBid)
            .set(BID_NOTICES.BID_METHOD, bidMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_CODE, jointSupplyMetadata.methodCode)
            .set(BID_NOTICES.JOINT_SUPPLY_METHOD_NAME, jointSupplyMetadata.methodName)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_RECEIPT_METHOD, jointSupplyMetadata.agreementReceiptMethod)
            .set(BID_NOTICES.JOINT_SUPPLY_AGREEMENT_DEADLINE_AT, jointSupplyMetadata.agreementDeadlineAt.toApplicationOffsetDateTime())
            .set(BID_NOTICES.REGIONAL_MANDATORY_JOINT_CONTRACT_RULE, jointSupplyMetadata.regionalMandatoryRule?.name)
            .set(BID_NOTICES.NOTICE_URL, noticeUrl)
            .set(BID_NOTICES.UPDATED_AT, savedAt)
            .set(BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM, deadlineReminderEligibilityField(deadlineChangedAt))
            .where(BID_NOTICES.BID_NTCE_NO.eq(bidNtceNo))
            .and(BID_NOTICES.BID_NTCE_ORD.eq(bidNtceOrd))
            .and(activeCondition())
            .and(BID_NOTICES.BID_TYPE.eq(bidType.name))
            .and(
                BID_NOTICES.SOURCE_VERSION_AT
                    .isNull
                    .or(BID_NOTICES.SOURCE_VERSION_AT.lt(sourceVersionAt)),
            )

    /**
     * IS DISTINCT FROM으로 null까지 구별하고 입력을 timestamp(6)으로 맞춰 DB에 저장되는 정밀도에서 비교한다.
     * CASE는 변경 전 행의 마감과 기준을 읽으며, 새 기준 값에는 행 잠금 후 읽은 deadlineChangedAt을 바인딩한다.
     * 기준 부재를 SQL NULL로 표현해야 하므로 반환 Field와 바인딩 값은 nullable이다.
     */
    private fun BidNoticeUpsertCommand.deadlineReminderEligibilityField(deadlineChangedAt: OffsetDateTime): Field<OffsetDateTime?> {
        val incomingDeadline =
            DSL
                .`val`(bidEndDate.toApplicationOffsetDateTime(), BID_NOTICES.BID_END_DATE.dataType)
                .cast(SQLDataType.TIMESTAMPWITHTIMEZONE(6))
        val changedAtOrNull = if (bidEndDate == null) null else deadlineChangedAt
        val changedBasis = DSL.`val`(changedAtOrNull, BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM.dataType)
        return DSL
            .`when`(BID_NOTICES.BID_END_DATE.isDistinctFrom(incomingDeadline), changedBasis)
            .otherwise(BID_NOTICES.DEADLINE_REMINDER_ELIGIBLE_FROM)
    }

    /** 출처 없는 기존 값과 과거 상세도 snapshot에 보존하며, 현재 값 여부는 domain이 판단한다. */
    private fun BidNoticesRecord.toDomain(): BidNotice =
        BidNotice(
            bidNtceNo = required(bidNtceNo, "저장된 공고번호가 없습니다."),
            bidNtceOrd = required(bidNtceOrd, "저장된 공고차수가 없습니다."),
            noticeName = required(noticeName, "저장된 공고명이 없습니다."),
            noticePublishedAt = noticePublishedAt.toApplicationLocalDateTime(),
            bidQualificationRegistrationDeadlineAt = bidQualificationRegistrationDeadlineAt.toApplicationLocalDateTime(),
            bidType = bidType.toEnum<BidType>("저장된 공고 유형이 올바르지 않습니다."),
            status = status.toEnum<BidNoticeStatus>("저장된 공고 상태가 올바르지 않습니다."),
            noticeChangedAt = noticeChangedAt.toApplicationLocalDateTime(),
            changeReason = changeReason,
            bidBeginDate = bidBeginDate.toApplicationLocalDateTime(),
            bidEndDate = bidEndDate.toApplicationLocalDateTime(),
            openDate = openDate.toApplicationLocalDateTime(),
            orderAgencyName = orderAgencyName,
            noticeAgencyOfficerName = noticeAgencyOfficerName,
            noticeAgencyOfficerPhone = noticeAgencyOfficerPhone,
            noticeAgencyOfficerEmail = noticeAgencyOfficerEmail,
            demandAgencyName = demandAgencyName,
            demandAgencyOfficerEmail = demandAgencyOfficerEmail,
            orderingRegionName = orderingRegionName,
            amountMetadata =
                BidNoticeAmountMetadata(
                    budgetAmount = budgetAmount?.let { Money.wons(it) },
                    estimatedPrice = estimatedPrice?.let { Money.wons(it) },
                    vatAmount = vatAmount?.let { Money.wons(it) },
                    priceDecisionMethodName = priceDecisionMethodName,
                ),
            procedureMetadata =
                BidNoticeProcedureMetadata(
                    referenceNumber = referenceNumber,
                    successfulBidMethodStandard = successfulBidMethodStandard,
                    internationalBid = internationalBid,
                    rebidAllowed = rebidAllowed,
                    bidSecurityCreditorName = bidSecurityCreditorName,
                ),
            eligibilityMetadata =
                BidNoticeEligibilityMetadata(
                    performanceCompetition = performanceCompetition,
                    manufacturingRestrictionRequired = manufacturingRestrictionRequired,
                    mutualMarketEntryAllowed = mutualMarketEntryAllowed,
                ),
            jointSupplyMetadata =
                BidNoticeJointSupplyMetadata(
                    methodCode = jointSupplyMethodCode,
                    methodName = jointSupplyMethodName,
                    agreementReceiptMethod = jointSupplyAgreementReceiptMethod,
                    agreementDeadlineAt = jointSupplyAgreementDeadlineAt.toApplicationLocalDateTime(),
                    regionalMandatoryRule =
                        regionalMandatoryJointContractRule.toNullableEnum<RegionalMandatoryJointContractRule>(
                            "저장된 지역의무공동도급 규칙이 올바르지 않습니다.",
                        ),
                ),
            contractMethod = contractMethod.toNullableEnum<ContractMethod>("저장된 계약방법이 올바르지 않습니다."),
            sourceVersionAt = sourceVersionAt,
            contractMethodDetailSnapshot =
                ContractMethodDetailSnapshot(
                    sourceVersionAt = contractMethodDetailSourceVersionAt,
                    sourcePayloadId = contractMethodDetailSourcePayloadId,
                    contractMethod = contractMethodDetailMethod.toNullableEnum<ContractMethod>("저장된 상세 계약방법이 올바르지 않습니다."),
                    grade = contractMethodGrade?.toInt(),
                    raw = contractMethodRaw,
                ),
            successfulBidMethod = successfulBidMethod,
            lowerBoundRate = lowerBoundRate,
            isLocalRestricted = isLocalRestricted ?: false,
            isIndustryRestricted = isIndustryRestricted ?: false,
            isSiteExplanationRequired = isSiteExplanationRequired ?: false,
            isPqRequired = isPqRequired ?: false,
            isDetailedBid = isDetailedBid ?: false,
            bidMethod = bidMethod,
            noticeUrl = noticeUrl,
        )

    private fun LocalDateTime?.toApplicationOffsetDateTime(): OffsetDateTime? = this?.atZone(clock.zone)?.toOffsetDateTime()

    private fun OffsetDateTime?.toApplicationLocalDateTime(): LocalDateTime? = this?.atZoneSameInstant(clock.zone)?.toLocalDateTime()

    private inline fun <reified T : Enum<T>> String?.toEnum(message: String): T =
        required(this, message).toNullableEnum<T>(message) ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> String?.toNullableEnum(message: String): T? {
        val value = this ?: return null
        return try {
            enumValueOf<T>(value)
        } catch (exception: IllegalArgumentException) {
            persistenceError(message)
        }
    }

    private fun String.toBidType(): BidType =
        try {
            BidType.valueOf(this)
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 공고 업무 유형이 올바르지 않습니다. bidType=$this")
        }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class ExistingReannouncementHistory(
        val isReannouncement: Boolean,
        val previousBidNoticeNo: String?,
        val previousBidNoticeId: Long?,
    )
}
