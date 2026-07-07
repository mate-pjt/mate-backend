package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryCandidate
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitSourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitSourcePayloadResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.generated.jooq.tables.records.BidNoticeLicenseLimitSourcePayloadsRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/**
 * 면허제한 원문과 정규화 결과를 PostgreSQL에 저장하는 jOOQ adapter다.
 *
 * 원문 JSON 저장은 requestKey unique 제약으로 멱등 처리하고,
 * 정규화 저장은 짧은 transaction 안에서 그룹/요건/허용업종/검색 인덱스를 함께 갱신한다.
 */
@Repository
class BidNoticeLicenseLimitSourcePayloadPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeLicenseLimitSourcePayloadPort {
    private val jsonMapper = JsonMapper.builder().build()

    /**
     * requestKey가 없으면 INSERT 하고, 이미 있으면 기존 row를 duplicate 결과로 반환한다.
     */
    override fun insertIfAbsent(command: BidNoticeLicenseLimitSourcePayloadInsertCommand): BidNoticeLicenseLimitSourcePayloadResult {
        val inserted =
            dsl
                .insertInto(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.SOURCE, command.source)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.OPERATION, command.operation)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_KEY, command.requestKey)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_NO, command.bidNtceNo)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.RAW_BID_NTCE_ORD, command.bidNtceOrd)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_PARAMS, JSONB.valueOf(command.requestParams.toJsonbString()))
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PAYLOAD_JSON, JSONB.valueOf(command.payloadJson.toJsonbString()))
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FETCHED_AT, command.fetchedAt)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.STATUS, BidNoticeLicenseLimitSourcePayloadStatus.RECEIVED.name)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_SCOPE, command.requestScope.name)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_RUN_ID, command.collectionRunId)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.COLLECTION_OPERATION, command.collectionOperation?.name)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.CREATED_AT, command.savedAt)
                .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.UPDATED_AT, command.savedAt)
                .onConflict(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_KEY)
                .doNothing()
                .returning()
                .fetchOne()
                ?.toResult(duplicate = false)

        return inserted
            ?: findByRequestKey(command.requestKey)?.copy(duplicate = true)
            ?: persistenceError("면허제한 원문 JSON 저장 후 requestKey를 다시 조회할 수 없습니다. requestKey=${command.requestKey}")
    }

    /**
     * 파싱 결과를 면허제한 정규화 테이블과 공고-업종 검색 인덱스에 저장한다.
     */
    @Transactional
    override fun normalize(command: BidNoticeLicenseLimitNormalizeCommand): BidNoticeLicenseLimitNormalizeResult {
        val bidNoticeIds = findBidNoticeIds(command.parsedItems)
        val industryMatches = findIndustryMatches(command.parsedItems)
        val normalizableItems = command.parsedItems.filter { bidNoticeIds[it.bidKey] != null }
        val missingBidNoticeFailures = command.parsedItems.filter { bidNoticeIds[it.bidKey] == null }.map { it.toMissingBidNoticeFailure() }

        val normalizedCounts =
            saveNormalizedItems(
                sourcePayloadId = command.sourcePayloadId,
                items = normalizableItems,
                bidNoticeIds = bidNoticeIds,
                industryMatches = industryMatches,
                savedAt = command.normalizedAt,
            )

        saveFailures(command.sourcePayloadId, command.itemFailures, missingBidNoticeFailures, command.normalizedAt)

        val succeededItemCount = normalizableItems.size
        val failedItemCount = command.itemFailures.size + missingBidNoticeFailures.size
        val status = statusFor(succeededItemCount, failedItemCount)
        val payload =
            updateProcessedPayload(
                sourcePayloadId = command.sourcePayloadId,
                status = status,
                processedAt = command.normalizedAt,
                itemCount = command.itemCount,
                succeededItemCount = succeededItemCount,
                failedItemCount = failedItemCount,
            )

        return BidNoticeLicenseLimitNormalizeResult(
            sourcePayloadId = payload.id,
            requestKey = payload.requestKey,
            status = payload.status,
            itemCount = payload.itemCount,
            succeededItemCount = payload.succeededItemCount,
            failedItemCount = payload.failedItemCount,
            normalizedGroupCount = normalizedCounts.groupCount,
            normalizedRequirementCount = normalizedCounts.requirementCount,
            normalizedAllowedIndustryCount = normalizedCounts.allowedIndustryCount,
            indexedIndustryCount = normalizedCounts.indexedIndustryCount,
        )
    }

    /**
     * 응답 envelope 오류처럼 item 단위로 나눌 수 없는 실패를 원문 JSON 저장 데이터에 기록한다.
     */
    override fun markBatchFailed(command: BidNoticeLicenseLimitSourcePayloadMarkFailedCommand): BidNoticeLicenseLimitSourcePayloadResult =
        dsl
            .update(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.STATUS, BidNoticeLicenseLimitSourcePayloadStatus.FAILED.name)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSED_AT, command.processedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.SUCCEEDED_ITEM_COUNT, 0)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FAILED_ITEM_COUNT, command.itemCount)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ERROR_MESSAGE, command.errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.UPDATED_AT, command.processedAt)
            .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ID.eq(command.id))
            .returning()
            .fetchOne()
            ?.toResult(duplicate = false)
            ?: persistenceError("면허제한 원문 JSON 저장 데이터 실패 상태를 저장할 수 없습니다. id=${command.id}")

    private fun findByRequestKey(requestKey: String): BidNoticeLicenseLimitSourcePayloadResult? =
        dsl
            .selectFrom(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.REQUEST_KEY.eq(requestKey))
            .fetchOne()
            ?.toResult(duplicate = false)

    private fun saveNormalizedItems(
        sourcePayloadId: Long,
        items: List<BidNoticeLicenseLimitNormalizeItem>,
        bidNoticeIds: Map<BidKey, Long>,
        industryMatches: IndustryMatches,
        savedAt: OffsetDateTime,
    ): NormalizedCounts {
        var groupCount = 0
        var requirementCount = 0
        var allowedIndustryCount = 0
        val indexPairs = mutableSetOf<BidNoticeIndustryIndexKey>()

        items
            .groupBy { LicenseLimitGroupKey(it.bidNtceNo, it.bidNtceOrd, it.groupNo) }
            .forEach { (groupKey, groupItems) ->
                val bidNoticeId = required(bidNoticeIds[groupKey.bidKey], "면허제한을 저장할 공고 id가 없습니다. key=${groupKey.bidKey}")
                val groupId = upsertGroup(sourcePayloadId, bidNoticeId, groupKey, savedAt)
                groupCount += 1

                groupItems.forEach { item ->
                    val requirementMatch = industryMatches.match(item.requiredLicense)
                    val requirementId = upsertRequirement(sourcePayloadId, groupId, item, requirementMatch, savedAt)
                    requirementCount += 1

                    deactivateAllowedIndustries(requirementId, savedAt)
                    item.allowedIndustries.forEach { candidate ->
                        val allowedMatch = industryMatches.match(candidate)
                        insertAllowedIndustry(requirementId, candidate, allowedMatch, savedAt)
                        allowedIndustryCount += 1
                        allowedMatch.industryId?.let { indexPairs += BidNoticeIndustryIndexKey(bidNoticeId, it) }
                    }

                    requirementMatch.industryId?.let { indexPairs += BidNoticeIndustryIndexKey(bidNoticeId, it) }
                }
            }

        syncIndustryIndexes(
            affectedBidNoticeIds = items.mapNotNull { bidNoticeIds[it.bidKey] }.toSet(),
            indexPairs = indexPairs,
            savedAt = savedAt,
        )

        return NormalizedCounts(
            groupCount = groupCount,
            requirementCount = requirementCount,
            allowedIndustryCount = allowedIndustryCount,
            indexedIndustryCount = indexPairs.size,
        )
    }

    private fun upsertGroup(
        sourcePayloadId: Long,
        bidNoticeId: Long,
        groupKey: LicenseLimitGroupKey,
        savedAt: OffsetDateTime,
    ): Long =
        dsl
            .insertInto(BID_NOTICE_LICENSE_LIMIT_GROUPS)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID, bidNoticeId)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO, groupKey.groupNo)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.RELATION_TO_OTHER_GROUPS, RELATION_OR)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_NO, groupKey.bidNtceNo)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_ORD, groupKey.bidNtceOrd)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.CREATED_AT, savedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.UPDATED_AT, savedAt)
            .onConflict(
                BID_NOTICE_LICENSE_LIMIT_GROUPS.SOURCE_PAYLOAD_ID,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_NO,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.RAW_BID_NTCE_ORD,
                BID_NOTICE_LICENSE_LIMIT_GROUPS.GROUP_NO,
            ).doUpdate()
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.BID_NOTICE_ID, bidNoticeId)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.DELETED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_LICENSE_LIMIT_GROUPS.UPDATED_AT, savedAt)
            .returning(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID)
            .fetchOne(BID_NOTICE_LICENSE_LIMIT_GROUPS.ID)
            ?: persistenceError("면허제한 그룹을 저장할 수 없습니다. key=$groupKey")

    private fun upsertRequirement(
        sourcePayloadId: Long,
        groupId: Long,
        item: BidNoticeLicenseLimitNormalizeItem,
        industryMatch: IndustryMatch,
        savedAt: OffsetDateTime,
    ): Long =
        dsl
            .insertInto(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID, groupId)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SOURCE_PAYLOAD_ID, sourcePayloadId)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO, item.sequenceNo)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.REQUIRED_INDUSTRY_ID, industryMatch.industryId)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.RAW_LICENSE_NAME, item.rawLicenseName)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_NAME, item.requiredLicense?.name)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE, item.requiredLicense?.code)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.MAJOR_FIELD_RAW, item.majorFieldRaw)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.RELATION_WITHIN_GROUP, RELATION_AND)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.MAPPING_STATUS, industryMatch.status)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.CREATED_AT, savedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.UPDATED_AT, savedAt)
            .onConflict(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.GROUP_ID, BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.SEQUENCE_NO)
            .doUpdate()
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.REQUIRED_INDUSTRY_ID, industryMatch.industryId)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.RAW_LICENSE_NAME, item.rawLicenseName)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_NAME, item.requiredLicense?.name)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.PARSED_LICENSE_CODE, item.requiredLicense?.code)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.MAJOR_FIELD_RAW, item.majorFieldRaw)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.MAPPING_STATUS, industryMatch.status)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.DELETED_AT, null as OffsetDateTime?)
            .set(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.UPDATED_AT, savedAt)
            .returning(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID)
            .fetchOne(BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS.ID)
            ?: persistenceError("면허제한 요구조건을 저장할 수 없습니다. sourceItemKey=${item.sourceItemKey}")

    private fun deactivateAllowedIndustries(
        requirementId: Long,
        savedAt: OffsetDateTime,
    ) {
        dsl
            .update(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.DELETED_AT, savedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.UPDATED_AT, savedAt)
            .where(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.REQUIREMENT_ID.eq(requirementId))
            .and(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.DELETED_AT.isNull)
            .execute()
    }

    private fun insertAllowedIndustry(
        requirementId: Long,
        candidate: BidNoticeLicenseLimitIndustryCandidate,
        industryMatch: IndustryMatch,
        savedAt: OffsetDateTime,
    ) {
        dsl
            .insertInto(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.REQUIREMENT_ID, requirementId)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.INDUSTRY_ID, industryMatch.industryId)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.RAW_INDUSTRY_NAME, candidate.rawText)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_NAME, candidate.name)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.PARSED_INDUSTRY_CODE, candidate.code)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.MAPPING_STATUS, industryMatch.status)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.RELATION_WITHIN_REQUIREMENT, RELATION_OR)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.CREATED_AT, savedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES.UPDATED_AT, savedAt)
            .execute()
    }

    private fun syncIndustryIndexes(
        affectedBidNoticeIds: Set<Long>,
        indexPairs: Set<BidNoticeIndustryIndexKey>,
        savedAt: OffsetDateTime,
    ) {
        deactivateStaleIndustryIndexes(affectedBidNoticeIds, indexPairs, savedAt)
        upsertIndustryIndexes(indexPairs, savedAt)
    }

    private fun deactivateStaleIndustryIndexes(
        affectedBidNoticeIds: Set<Long>,
        indexPairs: Set<BidNoticeIndustryIndexKey>,
        savedAt: OffsetDateTime,
    ) {
        if (affectedBidNoticeIds.isEmpty()) return

        val staleIds =
            dsl
                .select(BID_NOTICE_INDUSTRIES.ID, BID_NOTICE_INDUSTRIES.BID_NOTICE_ID, BID_NOTICE_INDUSTRIES.INDUSTRY_ID)
                .from(BID_NOTICE_INDUSTRIES)
                .where(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID.`in`(affectedBidNoticeIds))
                .and(BID_NOTICE_INDUSTRIES.SOURCE_TYPE.eq(SOURCE_TYPE_LICENSE_LIMIT))
                .and(BID_NOTICE_INDUSTRIES.DELETED_AT.isNull)
                .fetch { record ->
                    val key =
                        BidNoticeIndustryIndexKey(
                            bidNoticeId = required(record[BID_NOTICE_INDUSTRIES.BID_NOTICE_ID], "공고-업종 색인 공고 id가 없습니다."),
                            industryId = required(record[BID_NOTICE_INDUSTRIES.INDUSTRY_ID], "공고-업종 색인 업종 id가 없습니다."),
                        )
                    required(record[BID_NOTICE_INDUSTRIES.ID], "공고-업종 색인 id가 없습니다.") to key
                }.filterNot { (_, key) -> key in indexPairs }
                .map { (id, _) -> id }

        if (staleIds.isEmpty()) return

        dsl
            .update(BID_NOTICE_INDUSTRIES)
            .set(BID_NOTICE_INDUSTRIES.DELETED_AT, savedAt)
            .set(BID_NOTICE_INDUSTRIES.UPDATED_AT, savedAt)
            .where(BID_NOTICE_INDUSTRIES.ID.`in`(staleIds))
            .execute()
    }

    private fun upsertIndustryIndexes(
        indexPairs: Set<BidNoticeIndustryIndexKey>,
        savedAt: OffsetDateTime,
    ) {
        if (indexPairs.isEmpty()) return

        val queries =
            indexPairs.map { key ->
                dsl
                    .insertInto(BID_NOTICE_INDUSTRIES)
                    .set(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID, key.bidNoticeId)
                    .set(BID_NOTICE_INDUSTRIES.INDUSTRY_ID, key.industryId)
                    .set(BID_NOTICE_INDUSTRIES.IS_MAIN, false)
                    .set(BID_NOTICE_INDUSTRIES.SOURCE_TYPE, SOURCE_TYPE_LICENSE_LIMIT)
                    .set(BID_NOTICE_INDUSTRIES.CREATED_AT, savedAt)
                    .set(BID_NOTICE_INDUSTRIES.UPDATED_AT, savedAt)
                    .onConflict(BID_NOTICE_INDUSTRIES.BID_NOTICE_ID, BID_NOTICE_INDUSTRIES.INDUSTRY_ID, BID_NOTICE_INDUSTRIES.SOURCE_TYPE)
                    .where(BID_NOTICE_INDUSTRIES.DELETED_AT.isNull)
                    .doUpdate()
                    .set(BID_NOTICE_INDUSTRIES.DELETED_AT, null as OffsetDateTime?)
                    .set(BID_NOTICE_INDUSTRIES.UPDATED_AT, savedAt)
            }

        dsl.batch(queries).execute()
    }

    private fun saveFailures(
        sourcePayloadId: Long,
        parseFailures: List<BidNoticeLicenseLimitNormalizeFailure>,
        missingBidNoticeFailures: List<NormalizeFailure>,
        savedAt: OffsetDateTime,
    ) {
        val queries =
            parseFailures.map { it.toUpsertFailureQuery(sourcePayloadId, savedAt) } +
                missingBidNoticeFailures.map { it.toUpsertFailureQuery(sourcePayloadId, savedAt) }

        if (queries.isNotEmpty()) {
            dsl.batch(queries).execute()
        }
    }

    private fun BidNoticeLicenseLimitNormalizeFailure.toUpsertFailureQuery(
        sourcePayloadId: Long,
        savedAt: OffsetDateTime,
    ) = dsl
        .insertInto(BID_NOTICE_LICENSE_LIMIT_FAILURES)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID, sourcePayloadId)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ITEM_INDEX, itemIndex)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_FIELD, errorField)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.CREATED_AT, savedAt)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.UPDATED_AT, savedAt)
        .onConflict(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID, BID_NOTICE_LICENSE_LIMIT_FAILURES.ITEM_INDEX)
        .doUpdate()
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_FIELD, errorField)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.UPDATED_AT, savedAt)

    private fun NormalizeFailure.toUpsertFailureQuery(
        sourcePayloadId: Long,
        savedAt: OffsetDateTime,
    ) = dsl
        .insertInto(BID_NOTICE_LICENSE_LIMIT_FAILURES)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID, sourcePayloadId)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ITEM_INDEX, itemIndex)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_FIELD, null as String?)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.CREATED_AT, savedAt)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.UPDATED_AT, savedAt)
        .onConflict(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_PAYLOAD_ID, BID_NOTICE_LICENSE_LIMIT_FAILURES.ITEM_INDEX)
        .doUpdate()
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.SOURCE_ITEM_KEY, sourceItemKey)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_NO, bidNtceNo)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_BID_NTCE_ORD, bidNtceOrd)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_CODE, errorCode)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_FIELD, null as String?)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.ERROR_MESSAGE, errorMessage.take(MAX_ERROR_MESSAGE_LENGTH))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RAW_ITEM_JSON, JSONB.valueOf(rawItemJson.toJsonbString()))
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.RESOLUTION_STATUS, RESOLUTION_OPEN)
        .set(BID_NOTICE_LICENSE_LIMIT_FAILURES.UPDATED_AT, savedAt)

    private fun updateProcessedPayload(
        sourcePayloadId: Long,
        status: BidNoticeLicenseLimitSourcePayloadStatus,
        processedAt: OffsetDateTime,
        itemCount: Int,
        succeededItemCount: Int,
        failedItemCount: Int,
    ): BidNoticeLicenseLimitSourcePayloadResult =
        dsl
            .update(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.STATUS, status.name)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.PROCESSED_AT, processedAt)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ITEM_COUNT, itemCount)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.SUCCEEDED_ITEM_COUNT, succeededItemCount)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.FAILED_ITEM_COUNT, failedItemCount)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ERROR_MESSAGE, null as String?)
            .set(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.UPDATED_AT, processedAt)
            .where(BID_NOTICE_LICENSE_LIMIT_SOURCE_PAYLOADS.ID.eq(sourcePayloadId))
            .returning()
            .fetchOne()
            ?.toResult(duplicate = false)
            ?: persistenceError("면허제한 원문 JSON 저장 데이터 처리 상태를 저장할 수 없습니다. id=$sourcePayloadId")

    private fun findBidNoticeIds(items: List<BidNoticeLicenseLimitNormalizeItem>): Map<BidKey, Long> {
        if (items.isEmpty()) return emptyMap()

        val bidNtceNos = items.map { it.bidNtceNo }.distinct()
        val bidNtceOrds = items.map { it.bidNtceOrd }.distinct()

        return dsl
            .select(BID_NOTICES.ID, BID_NOTICES.BID_NTCE_NO, BID_NOTICES.BID_NTCE_ORD)
            .from(BID_NOTICES)
            .where(BID_NOTICES.BID_NTCE_NO.`in`(bidNtceNos))
            .and(BID_NOTICES.BID_NTCE_ORD.`in`(bidNtceOrds))
            .and(BID_NOTICES.DELETED_AT.isNull)
            .fetch { record ->
                BidKey(
                    bidNtceNo = required(record[BID_NOTICES.BID_NTCE_NO], "저장된 공고번호가 없습니다."),
                    bidNtceOrd = required(record[BID_NOTICES.BID_NTCE_ORD], "저장된 공고차수가 없습니다."),
                ) to required(record[BID_NOTICES.ID], "저장된 공고 id가 없습니다.")
            }.toMap()
    }

    private fun findIndustryMatches(items: List<BidNoticeLicenseLimitNormalizeItem>): IndustryMatches {
        val candidates = items.flatMap { listOfNotNull(it.requiredLicense) + it.allowedIndustries }
        val codes = candidates.mapNotNull { it.code }.distinct()
        val names = candidates.mapNotNull { it.name }.distinct()

        val byCode = findIndustryIdsByCode(codes)
        val byName = findIndustryIdsByName(names)

        return IndustryMatches(byCode, byName)
    }

    private fun findIndustryIdsByCode(codes: List<String>): Map<String, Long> {
        if (codes.isEmpty()) return emptyMap()

        return dsl
            .select(INDUSTRIES.CODE, INDUSTRIES.ID)
            .from(INDUSTRIES)
            .where(INDUSTRIES.CODE.`in`(codes))
            .and(INDUSTRIES.DELETED_AT.isNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .fetchMap(INDUSTRIES.CODE, INDUSTRIES.ID)
            .mapKeys { required(it.key, "저장된 업종 코드가 없습니다.") }
            .mapValues { required(it.value, "저장된 업종 id가 없습니다.") }
    }

    private fun findIndustryIdsByName(names: List<String>): Map<String, List<Long>> {
        if (names.isEmpty()) return emptyMap()

        return dsl
            .select(INDUSTRIES.NAME, INDUSTRIES.ID)
            .from(INDUSTRIES)
            .where(INDUSTRIES.NAME.`in`(names))
            .and(INDUSTRIES.DELETED_AT.isNull)
            .and(INDUSTRIES.IS_ACTIVE.isTrue)
            .fetchGroups(INDUSTRIES.NAME, INDUSTRIES.ID)
            .mapKeys { required(it.key, "저장된 업종명이 없습니다.") }
            .mapValues { entry -> entry.value.filterNotNull() }
    }

    private fun statusFor(
        succeededItemCount: Int,
        failedItemCount: Int,
    ): BidNoticeLicenseLimitSourcePayloadStatus =
        when {
            failedItemCount == 0 -> BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED
            succeededItemCount == 0 -> BidNoticeLicenseLimitSourcePayloadStatus.FAILED
            else -> BidNoticeLicenseLimitSourcePayloadStatus.PARTIALLY_PROCESSED
        }

    private fun BidNoticeLicenseLimitSourcePayloadsRecord.toResult(duplicate: Boolean): BidNoticeLicenseLimitSourcePayloadResult =
        BidNoticeLicenseLimitSourcePayloadResult(
            id = id ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 id가 없습니다."),
            requestKey = requestKey ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 requestKey가 없습니다."),
            bidNtceNo = rawBidNtceNo,
            bidNtceOrd = rawBidNtceOrd,
            requestParams = requestParams.toJsonNode("저장된 면허제한 원문 JSON 저장 데이터 requestParams가 올바르지 않습니다."),
            payloadJson = payloadJson.toJsonNode("저장된 면허제한 원문 JSON 저장 데이터 payloadJson이 올바르지 않습니다."),
            fetchedAt = fetchedAt ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 fetchedAt이 없습니다."),
            requestScope = toRequestScope(requestScope),
            collectionRunId = collectionRunId,
            collectionOperation = toCollectionOperation(collectionOperation),
            status = toStatus(status),
            itemCount = itemCount ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 itemCount가 없습니다."),
            succeededItemCount =
                succeededItemCount
                    ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 succeededItemCount가 없습니다."),
            failedItemCount =
                failedItemCount
                    ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 failedItemCount가 없습니다."),
            errorMessage = errorMessage,
            duplicate = duplicate,
        )

    private fun toStatus(value: String?): BidNoticeLicenseLimitSourcePayloadStatus =
        try {
            BidNoticeLicenseLimitSourcePayloadStatus.valueOf(value ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 status가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 면허제한 원문 JSON 저장 데이터 status가 올바르지 않습니다. status=$value")
        }

    private fun toRequestScope(value: String?): BidNoticeLicenseLimitRequestScope =
        try {
            BidNoticeLicenseLimitRequestScope.valueOf(value ?: persistenceError("저장된 면허제한 원문 JSON 저장 데이터 requestScope가 없습니다."))
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 면허제한 원문 JSON 저장 데이터 requestScope가 올바르지 않습니다. requestScope=$value")
        }

    private fun toCollectionOperation(value: String?): NaraCollectionRunOperation? {
        value ?: return null

        return try {
            NaraCollectionRunOperation.valueOf(value)
        } catch (_: IllegalArgumentException) {
            persistenceError("저장된 면허제한 원문 JSON 저장 데이터 수집 작업 이름이 올바르지 않습니다. operation=$value")
        }
    }

    private val BidNoticeLicenseLimitNormalizeItem.bidKey: BidKey
        get() = BidKey(bidNtceNo = bidNtceNo, bidNtceOrd = bidNtceOrd)

    private val LicenseLimitGroupKey.bidKey: BidKey
        get() = BidKey(bidNtceNo = bidNtceNo, bidNtceOrd = bidNtceOrd)

    private fun BidNoticeLicenseLimitNormalizeItem.toMissingBidNoticeFailure(): NormalizeFailure =
        NormalizeFailure(
            itemIndex = itemIndex,
            sourceItemKey = sourceItemKey,
            bidNtceNo = bidNtceNo,
            bidNtceOrd = bidNtceOrd,
            errorCode = ERROR_CODE_BID_NOTICE_NOT_FOUND,
            errorMessage = "면허제한 item이 가리키는 공고를 찾을 수 없습니다. bidNtceNo=$bidNtceNo, bidNtceOrd=$bidNtceOrd",
            rawItemJson = rawItemJson,
        )

    private fun JsonNode.toJsonbString(): String = toString()

    private fun JSONB?.toJsonNode(message: String): JsonNode {
        val json = this?.data() ?: persistenceError(message)

        return try {
            jsonMapper.readTree(json)
        } catch (_: JacksonException) {
            persistenceError(message)
        }
    }

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private data class BidKey(
        val bidNtceNo: String,
        val bidNtceOrd: String,
    )

    private data class LicenseLimitGroupKey(
        val bidNtceNo: String,
        val bidNtceOrd: String,
        val groupNo: Int,
    )

    private data class BidNoticeIndustryIndexKey(
        val bidNoticeId: Long,
        val industryId: Long,
    )

    private data class NormalizeFailure(
        val itemIndex: Int,
        val sourceItemKey: String,
        val bidNtceNo: String,
        val bidNtceOrd: String,
        val errorCode: String,
        val errorMessage: String,
        val rawItemJson: JsonNode,
    )

    private data class IndustryMatch(
        val industryId: Long?,
        val status: String,
    )

    private data class IndustryMatches(
        private val byCode: Map<String, Long>,
        private val byName: Map<String, List<Long>>,
    ) {
        /**
         * 업종 후보는 코드 우선, 이름 보조 순서로 매칭한다.
         */
        fun match(candidate: BidNoticeLicenseLimitIndustryCandidate?): IndustryMatch {
            if (candidate == null) return IndustryMatch(industryId = null, status = MAPPING_UNMAPPED)

            candidate.code?.let { code ->
                byCode[code]?.let { return IndustryMatch(industryId = it, status = MAPPING_MATCHED_BY_CODE) }
            }

            val nameMatches = candidate.name?.let { byName[it] }.orEmpty()
            return when (nameMatches.size) {
                1 -> IndustryMatch(industryId = nameMatches.first(), status = MAPPING_MATCHED_BY_NAME)
                0 -> IndustryMatch(industryId = null, status = MAPPING_UNMAPPED)
                else -> IndustryMatch(industryId = null, status = MAPPING_AMBIGUOUS_NAME)
            }
        }
    }

    private data class NormalizedCounts(
        val groupCount: Int,
        val requirementCount: Int,
        val allowedIndustryCount: Int,
        val indexedIndustryCount: Int,
    )

    private companion object {
        private const val RELATION_OR = "OR"
        private const val RELATION_AND = "AND"
        private const val SOURCE_TYPE_LICENSE_LIMIT = "LICENSE_LIMIT"
        private const val RESOLUTION_OPEN = "OPEN"
        private const val MAPPING_MATCHED_BY_CODE = "MATCHED_BY_CODE"
        private const val MAPPING_MATCHED_BY_NAME = "MATCHED_BY_NAME"
        private const val MAPPING_AMBIGUOUS_NAME = "AMBIGUOUS_NAME"
        private const val MAPPING_UNMAPPED = "UNMAPPED"
        private const val ERROR_CODE_BID_NOTICE_NOT_FOUND = "BID_NOTICE_NOT_FOUND"
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
