package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import org.springframework.stereotype.Component

/**
 * 나라장터 inclsnLcns 문자열을 업종 간 허용 관계로 해석하는 순수 parser다.
 *
 * JSON envelope와 DB를 알지 않으며 bracket group 문법과 group 내부 불변식만 검증한다.
 */
@Component
class NaraIndustryInclusionRelationParser {
    /**
     * 공식 토큰의 제한→허용 방향을 보존하고 같은 쌍의 반복을 최소 순번으로 합친다.
     *
     * @param includedLicenseText 해당 item의 관계 원문. null/blank는 정상 빈 관측이다.
     * @param currentIndustryCode 바깥 item의 코드. 관계 양끝 중 하나여야 하며 방향은 정하지 않는다.
     * @return 검증된 관계 목록. 문법·순번·이름 충돌 또는 자기 관계이면 빈 목록과 안전한 오류를 반환한다.
     */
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
        val byPair = linkedMapOf<Pair<String, String>, NaraIndustryInclusionRelation>()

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

            val pair = relation.sourceIndustryCode to relation.includedIndustryCode
            val codeRelation = byPair[pair]
            if (codeRelation != null && !codeRelation.hasSameRelationMeaning(relation)) {
                return NaraIndustryInclusionRelationParseResult.failure(
                    "inclsnLcns 같은 제한·허용 쌍의 이름이 충돌합니다. groupIndex=${index + 1}",
                )
            }

            bySequence.putIfAbsent(relation.sequenceNo, relation)
            if (codeRelation == null || relation.sequenceNo < codeRelation.sequenceNo) {
                byPair[pair] = relation
            }
        }

        return NaraIndustryInclusionRelationParseResult.success(byPair.values.toList())
    }

    /** 순번은 위치일 뿐이며 두 코드와 두 이름이 같으면 같은 관계 의미다. */
    private fun NaraIndustryInclusionRelation.hasSameRelationMeaning(other: NaraIndustryInclusionRelation): Boolean =
        sourceIndustryCode == other.sourceIndustryCode &&
            sourceIndustryName == other.sourceIndustryName &&
            includedIndustryCode == other.includedIndustryCode &&
            includedIndustryName == other.includedIndustryName

    /** 대괄호와 쉼표 구조를 전부 검증해 불완전 원문의 일부만 채택하지 않는다. */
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

    /** [순번^제한코드^제한명^허용코드^허용명]을 읽고 바깥 코드의 양끝 소속만 확인한다. */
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
            tokens[3].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 허용 업종 코드가 비어 있습니다. groupIndex=$groupIndex")
        val includedIndustryName =
            tokens[4].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 허용 업종명이 비어 있습니다. groupIndex=$groupIndex")
        val sourceIndustryCode =
            tokens[1].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 기준 업종 코드가 비어 있습니다. groupIndex=$groupIndex")
        val sourceIndustryName =
            tokens[2].takeIf(String::isNotBlank)
                ?: return ParsedGroup.failure("inclsnLcns 기준 업종명이 비어 있습니다. groupIndex=$groupIndex")

        if (sourceIndustryCode == includedIndustryCode) {
            return ParsedGroup.failure("inclsnLcns 자기 관계는 허용하지 않습니다. groupIndex=$groupIndex")
        }
        if (currentIndustryCode != sourceIndustryCode && currentIndustryCode != includedIndustryCode) {
            return ParsedGroup.failure(
                "inclsnLcns 양끝 코드가 현재 item과 다릅니다. " +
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
