package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeDateType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeJointContract
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** DB에 보관할 조건·카드 JSON 형식을 소유한다. 개인정보와 원문 JSON을 오류·진단 문자열에 담지 않는다. */
@Component
class MatchedBidEmailSnapshotSerializer(
    private val mapper: ObjectMapper,
) {
    // 중복 필드와 JSON 뒤의 추가 값도 깨진 저장 형식이다. 공용 HTTP mapper 설정은 바꾸지 않는다.
    private val reader =
        mapper
            .reader()
            .with(
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                // 소수 기초금액을 double로 거치지 않고 저장한 숫자 그대로 읽는다.
                DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,
            )

    /**
     * @param value 추천 조회에 실제로 사용한 필터와 출처. 회사 원본 정보는 포함하지 않는다.
     * @return 숫자 schemaVersion=1과 명시적인 필터 필드만 담긴 저장 JSON
     * @throws MateException 직렬화 실패 시 원문을 노출하지 않는 내부 오류
     */
    fun writeFilter(value: PersonalBidNoticeFilterResult): String =
        safely {
            val f = value.filter
            mapper.writeValueAsString(
                mapOf(
                    "schemaVersion" to 1,
                    "source" to value.source.name,
                    "version" to value.version,
                    "filter" to
                        mapOf(
                            "bidTypes" to f.bidTypes.map { it.name }.sorted(),
                            "regionCodes" to f.regionCodes.sorted(),
                            "industryCodes" to f.industryCodes.sorted(),
                            "contractMethods" to f.contractMethods.map { it.name }.sorted(),
                            "dateType" to f.dateType?.name,
                            "dateFrom" to f.dateFrom?.toString(),
                            "dateTo" to f.dateTo?.toString(),
                            "amountType" to f.amountType?.name,
                            "amountMin" to f.amountMin,
                            "amountMax" to f.amountMax,
                            "regionOnly" to f.regionOnly,
                            "jointContract" to f.jointContract.name,
                        ),
                ),
            )
        }

    /**
     * @param json 이 기능이 저장한 필터 JSON. 회사 정보 자체를 복원하지 않는다.
     * @return 저장 당시 필터와 출처. canImportCompany는 추천 조건이 아니므로 false, version null은 저장 개인 버전 부재다.
     * @throws MateException 버전·필드·타입·도메인 조합이 잘못되면 자동 보정 없이 내부 오류
     */
    fun readFilter(json: String): PersonalBidNoticeFilterResult =
        safely {
            val root = root(json, setOf("schemaVersion", "source", "version", "filter"))
            val f = field(root, "filter")
            shape(
                f,
                setOf(
                    "bidTypes",
                    "regionCodes",
                    "industryCodes",
                    "contractMethods",
                    "dateType",
                    "dateFrom",
                    "dateTo",
                    "amountType",
                    "amountMin",
                    "amountMax",
                    "regionOnly",
                    "jointContract",
                ),
            )
            PersonalBidNoticeFilterResult(
                PersonalBidNoticeFilterSource.valueOf(text(root, "source")),
                number(root, "version"),
                false,
                PersonalBidNoticeFilter(
                    bidTypes = strings(f, "bidTypes").map(BidType::valueOf).toSet(),
                    regionCodes = strings(f, "regionCodes"),
                    industryCodes = strings(f, "industryCodes"),
                    contractMethods = strings(f, "contractMethods").map(ContractMethod::valueOf).toSet(),
                    dateType = nullableText(f, "dateType")?.let(PersonalBidNoticeDateType::valueOf),
                    dateFrom = nullableText(f, "dateFrom")?.let(LocalDate::parse),
                    dateTo = nullableText(f, "dateTo")?.let(LocalDate::parse),
                    amountType = nullableText(f, "amountType")?.let(PersonalBidNoticeAmountType::valueOf),
                    amountMin = number(f, "amountMin"),
                    amountMax = number(f, "amountMax"),
                    regionOnly = boolean(f, "regionOnly"),
                    jointContract = PersonalBidNoticeJointContract.valueOf(text(f, "jointContract")),
                ),
            )
        }

    /**
     * @param card 조회 당시 공고와 추천 분류 전체
     * @return 숫자 schemaVersion=1의 카드 저장 JSON. null 분류·일정·금액을 그대로 보존한다.
     * @throws MateException 직렬화 실패 시 내용을 숨긴 내부 오류
     */
    fun writeCard(card: MatchedBidEmailCard): String =
        safely {
            mapper.writeValueAsString(
                mapOf(
                    "schemaVersion" to 1,
                    "bidNoticeId" to card.bidNoticeId,
                    "noticeName" to card.noticeName,
                    "bidType" to card.bidType.name,
                    "demandAgencyName" to card.demandAgencyName,
                    "bidEndAt" to card.bidEndAt?.toString(),
                    "estimatedPrice" to card.estimatedPrice,
                    "classifications" to card.classifications.map { mapOf("bidClsfcNo" to it.bidClsfcNo, "baseAmount" to it.baseAmount) },
                ),
            )
        }

    /**
     * @param json 이 기능이 저장한 카드 JSON
     * @return 저장 당시 카드. 현재 공고나 개인 필터를 다시 조회하지 않는다.
     * @throws MateException 버전·타입·필드·분류 중복 등이 잘못되면 내부 오류로 거부하며 원문은 노출하지 않는다.
     */
    fun readCard(json: String): MatchedBidEmailCard =
        safely {
            val root =
                root(
                    json,
                    setOf(
                        "schemaVersion",
                        "bidNoticeId",
                        "noticeName",
                        "bidType",
                        "demandAgencyName",
                        "bidEndAt",
                        "estimatedPrice",
                        "classifications",
                    ),
                )
            val classifications = field(root, "classifications")
            require(classifications.isArray)
            MatchedBidEmailCard(
                requireNotNull(number(root, "bidNoticeId")),
                text(root, "noticeName"),
                BidType.valueOf(text(root, "bidType")),
                nullableText(root, "demandAgencyName"),
                nullableText(root, "bidEndAt")?.let(Instant::parse),
                number(root, "estimatedPrice"),
                classifications.toList().map {
                    shape(it, setOf("bidClsfcNo", "baseAmount"))
                    MatchedBidEmailClassification(nullableText(it, "bidClsfcNo"), decimal(it, "baseAmount"))
                },
            )
        }

    /** JSON 바인딩 오류의 메시지·cause에는 원문 일부가 포함될 수 있어 외부로 연결하지 않는다. */
    private fun <T> safely(block: () -> T): T =
        try {
            block()
        } catch (_: Exception) {
            throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, "맞춤 공고 이메일 저장 형식이 올바르지 않습니다.")
        }

    /** 버전은 문자열/실수/누락/null을 허용하지 않는다. 알 수 없는 필드도 조용히 무시하지 않는다. */
    private fun root(
        json: String,
        names: Set<String>,
    ): JsonNode {
        val root = reader.readTree(json)
        shape(root, names)
        require(number(root, "schemaVersion") == 1L)
        return root
    }

    /** 명시 null과 필드 누락을 구별하기 위해 nullable 값도 필드 존재를 먼저 검사한다. */
    private fun shape(
        node: JsonNode,
        names: Set<String>,
    ) {
        require(node.isObject && node.properties().map { it.key }.toSet() == names)
    }

    /** 필드 누락을 거부한다. 명시적인 JSON null은 돌려줘 각 필드의 nullable 계약에서 따로 판단하게 한다. */
    private fun field(
        node: JsonNode,
        name: String,
    ): JsonNode = requireNotNull(node.get(name))

    /** 문자열 타입 확인 뒤 null도 거부해 공고명·출처 같은 필수 문자열을 복원한다. */
    private fun text(
        node: JsonNode,
        name: String,
    ): String = requireNotNull(nullableText(node, name))

    /** 문자열만 허용하고 숫자·boolean을 문자로 강제 변환하지 않는다. null은 미확인 표시 값이다. */
    private fun nullableText(
        node: JsonNode,
        name: String,
    ): String? {
        val value = field(node, name)
        if (value.isNull) return null
        require(value.isString)
        return value.stringValue()
    }

    /** 손실 없는 정수만 읽는다. 숫자 문자열·소수·Long 범위 밖 값은 저장 오류다. */
    private fun number(
        node: JsonNode,
        name: String,
    ): Long? {
        val value = field(node, name)
        if (value.isNull) return null
        require(value.isIntegralNumber && value.canConvertToLong())
        return value.longValue()
    }

    /** 숫자만 손실 없이 읽는다. 기존 정수 기초금액과 단가계약 소수 기초금액을 모두 받고 숫자 문자열은 저장 오류다. */
    private fun decimal(
        node: JsonNode,
        name: String,
    ): BigDecimal? {
        val value = field(node, name)
        if (value.isNull) return null
        require(value.isIntegralNumber || value.isBigDecimal)
        return value.decimalValue()
    }

    /** strict boolean으로 빈 필터의 false도 그대로 복원한다. */
    private fun boolean(
        node: JsonNode,
        name: String,
    ): Boolean {
        val value = field(node, name)
        require(value.isBoolean)
        return value.booleanValue()
    }

    /** 문자열 배열만 받고 중복 선택값은 저장 형식 오류로 거부한다. */
    private fun strings(
        node: JsonNode,
        name: String,
    ): Set<String> {
        val values = field(node, name)
        require(values.isArray && values.all { it.isString })
        val result = values.toList().map { it.stringValue() }
        require(result.distinct().size == result.size)
        return result.toSet()
    }
}
