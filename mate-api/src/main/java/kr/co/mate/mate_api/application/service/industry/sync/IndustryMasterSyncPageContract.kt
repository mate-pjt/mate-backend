package kr.co.mate.mate_api.application.service.industry.sync

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunRecord
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.HexFormat

/** 고정 FULL 페이지 조건과 원문 구조의 최소 귀속 근거만 검산한다. item 의미 해석·성과 판정은 parser/worker가 소유한다. */
@Component
class IndustryMasterSyncPageContract {
    private val mapper = JsonMapper.builder().build()

    /**
     * 등록 회차와 고정 페이지 요청을 대조한다. 표시 날짜는 유효한 날짜인지 확인하지만 identity에는 넣지 않는다.
     * @param command FULL 원문 접수 요청
     * @param run 먼저 잠근 등록 회차
     * @throws MateException 필터/형식 불일치는 I004, 다른 key·회차 귀속은 I006
     */
    fun validateIdentity(
        command: IndustrySourcePayloadIngestCommand,
        run: IndustryMasterSyncRunRecord,
    ) {
        val page = command.pageNo ?: invalid()
        val params = command.requestParams
        if (page <= 0 ||
            command.syncRunId != run.id ||
            !params.isObject ||
            params.properties().map { it.key }.toSet() != setOf("pageNo", "numOfRows", "type", "snapshotDate") ||
            !params.path("pageNo").isIntegralNumber ||
            !params.path("pageNo").canConvertToInt() ||
            params.path("pageNo").intValue() != page ||
            !params.path("numOfRows").isIntegralNumber ||
            !params.path("numOfRows").canConvertToInt() ||
            params.path("numOfRows").intValue() != run.numOfRows ||
            !params.path("type").isString ||
            params.path("type").stringValue() != "json" ||
            !params.path("snapshotDate").isString
        ) {
            invalid()
        }
        try {
            LocalDate.parse(params.path("snapshotDate").stringValue())
        } catch (_: DateTimeParseException) {
            invalid()
        }
        if (command.requestKey != "NARA:getIndstrytyBaseLawrgltInfoList:syncRunId=${run.id}:page=$page") {
            throw MateException(IndustryErrorCode.INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT)
        }
    }

    /**
     * page1 총수로 범위를 고정하고 page2 선접수·서로 다른 총수·범위 밖 페이지를 거절한다.
     * @param command 귀속 조건을 확인한 새 페이지
     * @param run 잠근 회차의 기존 metadata
     * @return 원천 총수와 max(1,ceil(total/rows))
     * @throws MateException 구조 오류는 I004, 이미 고정된 회차와 불일치는 I006
     */
    fun metadata(
        command: IndustrySourcePayloadIngestCommand,
        run: IndustryMasterSyncRunRecord,
    ): IndustryMasterSyncPageMetadata {
        val page = command.pageNo ?: invalid()
        val body = command.payloadJson.path("response").path("body")
        val total = metadataInteger(body.path("totalCount"), 0)
        if (metadataInteger(body.path("pageNo"), 1) != page || metadataInteger(body.path("numOfRows"), 1) != run.numOfRows) invalid()
        val pages = maxOf(1L, (total.toLong() + run.numOfRows - 1) / run.numOfRows).toInt()
        if (page > pages ||
            run.totalCount == null &&
            page != 1 ||
            run.totalCount != null &&
            (run.totalCount != total || run.expectedPageCount != pages)
        ) {
            throw MateException(IndustryErrorCode.INDUSTRY_SYNC_IDEMPOTENCY_CONFLICT)
        }
        return IndustryMasterSyncPageMetadata(total, pages)
    }

    /**
     * 객체 key 순서만 정렬하고 배열 순서·문자열·수치 표현은 보존한다.
     * @param body 불변 원문 JSON
     * @return UTF-8 canonical 내용의 소문자 SHA256. 동일성은 저장 JSON과 고정 조건도 함께 검산한다.
     */
    fun contentHash(body: JsonNode): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical(body).toByteArray(Charsets.UTF_8)))

    /** 외부 metadata는 JSON 정수나 ASCII 십진 문자열만 수용한다. boolean·실수·overflow는 0으로 바꾸지 않는다. */
    private fun metadataInteger(
        node: JsonNode,
        minimum: Int,
    ): Int {
        val value =
            when {
                node.isIntegralNumber && node.canConvertToInt() -> node.intValue()
                node.isString && node.stringValue().matches(Regex("[0-9]+")) -> node.stringValue().toIntOrNull()
                else -> null
            } ?: invalid()
        if (value < minimum) invalid()
        return value
    }

    /** 객체 순서 차이가 재전송 충돌을 만들지 않도록 재귀적으로 key만 정렬한다. */
    private fun canonical(node: JsonNode): String =
        when {
            node.isObject ->
                node.properties().sortedBy { it.key }.joinToString(",", "{", "}") {
                    mapper.writeValueAsString(it.key) + ":" +
                        canonical(it.value)
                }
            node.isArray -> node.joinToString(",", "[", "]") { canonical(it) }
            else -> node.toString()
        }

    private fun invalid(): Nothing = throw MateException(IndustryErrorCode.INVALID_INDUSTRY_SYNC_CONTRACT)
}

/** 첫 페이지의 고정 총수와 기대 페이지 수. 실제 item 수·완결성은 completion에서 다시 검산한다. */
data class IndustryMasterSyncPageMetadata(
    val totalCount: Int,
    val expectedPageCount: Int,
)
