package kr.co.mate.mate_api.application.service.bid.bidnoticelist

import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeConstructionCapabilityLimitParseResult
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeConstructionCapabilityLimitParsedEntry
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser.NaraBidNoticeConstructionCapabilityLimitParser
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimit
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode

/** bounded parser 결과에 전용 업종 해석만 적용해 공고 item 원자 준비 결과를 만든다. */
@Service
class BidNoticeConstructionCapabilityLimitPreparationService(
    private val parser: NaraBidNoticeConstructionCapabilityLimitParser,
    private val industryResolver: BidNoticeConstructionCapabilityIndustryResolver,
) {
    /** source payload의 공고 item을 모두 파싱한 뒤 한 reference snapshot으로 업종을 해석한다. */
    fun prepareAll(rawItems: List<JsonNode>): List<BidNoticeConstructionCapabilityLimitPreparationResult> {
        val parsedResults = rawItems.map(parser::parse)
        val parsedEntries =
            parsedResults
                .filterIsInstance<NaraBidNoticeConstructionCapabilityLimitParseResult.Success>()
                .flatMap { it.entries }
        val resolutions =
            industryResolver
                .resolveAll(
                    parsedEntries.map { entry ->
                        BidNoticeConstructionCapabilityIndustryLookup(entry.rawIndustryCode, entry.rawIndustryName)
                    },
                ).iterator()

        return parsedResults.map { parsed ->
            when (parsed) {
                is NaraBidNoticeConstructionCapabilityLimitParseResult.Failure ->
                    BidNoticeConstructionCapabilityLimitPreparationResult.Failure(parsed.safeMessage)

                is NaraBidNoticeConstructionCapabilityLimitParseResult.Success ->
                    BidNoticeConstructionCapabilityLimitPreparationResult.Success(
                        parsed.entries.map { entry -> resolve(entry, resolutions.next()) },
                    )
            }
        }
    }

    private fun resolve(
        entry: NaraBidNoticeConstructionCapabilityLimitParsedEntry,
        resolution: BidNoticeConstructionCapabilityIndustryResolution,
    ): BidNoticeConstructionCapabilityLimit =
        BidNoticeConstructionCapabilityLimit(
            groupNo = entry.groupNo,
            sequenceNo = entry.sequenceNo,
            rawEntry = entry.rawEntry,
            rawIndustryName = entry.rawIndustryName,
            rawIndustryCode = entry.rawIndustryCode,
            requiredAmountKrw = entry.requiredAmountKrw,
            mappingStatus = resolution.mappingStatus,
            matchedIndustry = resolution.matchedIndustry,
            industryReferenceMappingId = resolution.industryReferenceMappingId,
        )
}

/** 한 공고 item 전체가 저장 가능하거나 전체 제외되어야 함을 표현한다. */
sealed interface BidNoticeConstructionCapabilityLimitPreparationResult {
    data class Success(
        val limits: List<BidNoticeConstructionCapabilityLimit>,
    ) : BidNoticeConstructionCapabilityLimitPreparationResult

    data class Failure(
        val safeMessage: String,
    ) : BidNoticeConstructionCapabilityLimitPreparationResult
}
