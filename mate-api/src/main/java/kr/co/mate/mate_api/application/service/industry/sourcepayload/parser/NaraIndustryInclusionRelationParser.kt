package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import org.springframework.stereotype.Component

/**
 * 나라장터 inclsnLcns 문자열을 업종 간 허용 관계로 해석하는 순수 parser다.
 *
 * JSON envelope와 DB를 알지 않으며 bracket group 문법과 group 내부 불변식만 검증한다.
 */
@Component
class NaraIndustryInclusionRelationParser {
    fun parse(
        includedLicenseText: String?,
        currentIndustryCode: String,
    ): NaraIndustryInclusionRelationParseResult {
        if (includedLicenseText.isNullOrBlank()) {
            return NaraIndustryInclusionRelationParseResult.success(emptyList())
        }

        val groups = parseGroups(includedLicenseText)
        if (groups.errorMessage != null) {
            return NaraIndustryInclusionRelationParseResult.failure(groups.errorMessage)
        }

        val bySequence = linkedMapOf<Int, NaraIndustryInclusionRelation>()
        val byIncludedCode = linkedMapOf<String, NaraIndustryInclusionRelation>()

        groups.values.forEachIndexed { index, group ->
            val parsedGroup = parseGroup(group, currentIndustryCode, index + 1)
            if (parsedGroup.errorMessage != null) {
                return NaraIndustryInclusionRelationParseResult.failure(parsedGroup.errorMessage)
            }
            val relation = parsedGroup.relation ?: error("성공한 inclsnLcns group 결과에 관계가 없습니다.")

            if (relation.sequenceNo in bySequence) {
                return NaraIndustryInclusionRelationParseResult.failure(
                    "inclsnLcns 순번이 다른 관계에 중복 사용됐습니다. sequenceNo=${relation.sequenceNo}",
                )
            }

            val codeRelation = byIncludedCode[relation.includedIndustryCode]
            if (codeRelation != null && !codeRelation.hasSameRelationMeaning(relation)) {
                return NaraIndustryInclusionRelationParseResult.failure(
                    "inclsnLcns 허용 업종 코드가 서로 다른 의미로 중복됐습니다. includedIndustryCode=${relation.includedIndustryCode}",
                )
            }

            bySequence.putIfAbsent(relation.sequenceNo, relation)
            byIncludedCode.putIfAbsent(relation.includedIndustryCode, relation)
        }

        return NaraIndustryInclusionRelationParseResult.success(byIncludedCode.values.toList())
    }

    private fun NaraIndustryInclusionRelation.hasSameRelationMeaning(other: NaraIndustryInclusionRelation): Boolean =
        sourceIndustryCode == other.sourceIndustryCode &&
            sourceIndustryName == other.sourceIndustryName &&
            includedIndustryCode == other.includedIndustryCode &&
            includedIndustryName == other.includedIndustryName

    private fun parseGroups(value: String): ParsedGroups {
        val groups = mutableListOf<String>()
        var cursor = 0

        while (cursor < value.length) {
            cursor = value.skipWhitespace(cursor)
            if (cursor >= value.length || value[cursor] != '[') {
                return ParsedGroups.failure("inclsnLcns group 시작 문자가 '['가 아닙니다. offset=$cursor")
            }

            val end = value.indexOf(']', startIndex = cursor + 1)
            if (end < 0 || value.substring(cursor + 1, end).contains('[')) {
                return ParsedGroups.failure("inclsnLcns group 닫힘 문자가 올바르지 않습니다. offset=$cursor")
            }

            groups += value.substring(cursor + 1, end)
            cursor = value.skipWhitespace(end + 1)
            if (cursor >= value.length) break
            if (value[cursor] != ',') {
                return ParsedGroups.failure("inclsnLcns group 구분자가 ','가 아닙니다. offset=$cursor")
            }

            cursor = value.skipWhitespace(cursor + 1)
            if (cursor >= value.length) {
                return ParsedGroups.failure("inclsnLcns 마지막 group 뒤에 빈 값이 있습니다.")
            }
        }

        return ParsedGroups(values = groups, errorMessage = null)
    }

    private fun parseGroup(
        group: String,
        currentIndustryCode: String,
        groupIndex: Int,
    ): ParsedGroup {
        val tokens = group.split(TOKEN_DELIMITER).map(String::trim)
        if (tokens.size != GROUP_TOKEN_COUNT) {
            return ParsedGroup.failure("inclsnLcns group token 수가 올바르지 않습니다. groupIndex=$groupIndex")
        }

        val sequenceNo =
            tokens[0].toIntOrNull()?.takeIf { it > 0 }
                ?: return ParsedGroup.failure("inclsnLcns 순번이 양의 정수가 아닙니다. groupIndex=$groupIndex")
        val includedIndustryCode =
            tokens[1].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 허용 업종 코드가 비어 있습니다. groupIndex=$groupIndex")
        val includedIndustryName =
            tokens[2].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 허용 업종명이 비어 있습니다. groupIndex=$groupIndex")
        val sourceIndustryCode =
            tokens[3].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 기준 업종 코드가 비어 있습니다. groupIndex=$groupIndex")
        val sourceIndustryName =
            tokens[4].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 기준 업종명이 비어 있습니다. groupIndex=$groupIndex")

        if (sourceIndustryCode != currentIndustryCode) {
            return ParsedGroup.failure(
                "inclsnLcns 기준 업종 코드가 현재 item과 다릅니다. " +
                    "groupIndex=$groupIndex, itemCode=$currentIndustryCode, sourceIndustryCode=$sourceIndustryCode",
            )
        }

        return ParsedGroup.success(
            NaraIndustryInclusionRelation(
                sequenceNo = sequenceNo,
                sourceIndustryCode = sourceIndustryCode,
                sourceIndustryName = sourceIndustryName,
                includedIndustryCode = includedIndustryCode,
                includedIndustryName = includedIndustryName,
            ),
        )
    }

    private fun String.skipWhitespace(startIndex: Int): Int {
        var index = startIndex
        while (index < length && this[index].isWhitespace()) index++
        return index
    }

    private data class ParsedGroups(
        val values: List<String>,
        val errorMessage: String?,
    ) {
        companion object {
            fun failure(message: String): ParsedGroups = ParsedGroups(emptyList(), message)
        }
    }

    private data class ParsedGroup(
        val relation: NaraIndustryInclusionRelation?,
        val errorMessage: String?,
    ) {
        companion object {
            fun success(relation: NaraIndustryInclusionRelation): ParsedGroup = ParsedGroup(relation, null)

            fun failure(message: String): ParsedGroup = ParsedGroup(null, message)
        }
    }

    private companion object {
        private const val TOKEN_DELIMITER = '^'
        private const val GROUP_TOKEN_COUNT = 5
    }
}
