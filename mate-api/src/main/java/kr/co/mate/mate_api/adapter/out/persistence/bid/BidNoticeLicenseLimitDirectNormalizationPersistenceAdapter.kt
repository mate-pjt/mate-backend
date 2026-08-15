package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitDirectNormalizationPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryCandidate
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeFailure
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitNormalizeItem
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitNormalizeResult
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_ALLOWED_INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_FAILURES
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_LICENSE_LIMIT_REQUIREMENTS
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Repository
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * 나라장터 면허제한 응답에서 직접 확인된 그룹·요건·허용업종·실패만 저장한다.
 */
@Repository
class BidNoticeLicenseLimitDirectNormalizationPersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeLicenseLimitDirectNormalizationPort {
    /**
     * 파싱 결과를 면허제한 그룹·요건·직접 허용업종·실패 기록으로 저장한다.
     */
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
        return BidNoticeLicenseLimitNormalizeResult(
            sourcePayloadId = command.sourcePayloadId,
            itemCount = command.itemCount,
            succeededItemCount = succeededItemCount,
            failedItemCount = failedItemCount,
            normalizedGroupCount = normalizedCounts.groupCount,
            normalizedRequirementCount = normalizedCounts.requirementCount,
            normalizedAllowedIndustryCount = normalizedCounts.allowedIndustryCount,
            indexedIndustryCount = 0,
        )
    }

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
                    }
                }
            }

        return NormalizedCounts(
            groupCount = groupCount,
            requirementCount = requirementCount,
            allowedIndustryCount = allowedIndustryCount,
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
            .orderBy(BID_NOTICES.BID_NTCE_NO.asc(), BID_NOTICES.BID_NTCE_ORD.asc(), BID_NOTICES.ID.asc())
            .forUpdate()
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
    )

    private companion object {
        private const val RELATION_OR = "OR"
        private const val RELATION_AND = "AND"
        private const val RESOLUTION_OPEN = "OPEN"
        private const val MAPPING_MATCHED_BY_CODE = "MATCHED_BY_CODE"
        private const val MAPPING_MATCHED_BY_NAME = "MATCHED_BY_NAME"
        private const val MAPPING_AMBIGUOUS_NAME = "AMBIGUOUS_NAME"
        private const val MAPPING_UNMAPPED = "UNMAPPED"
        private const val ERROR_CODE_BID_NOTICE_NOT_FOUND = "BID_NOTICE_NOT_FOUND"
        private const val MAX_ERROR_MESSAGE_LENGTH = 1000
    }
}
