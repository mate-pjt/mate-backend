package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionRelationUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationCommand
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterSourcePayloadNormalizationItem
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.command.IndustrySourcePayloadInsertCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParsedItem
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 업종 원문 ingest 흐름에서 사용하는 값 변환 확장 함수 모음이다.
 *
 * @receiver 검증된 접수 요청이며 body와 최초 수집 시각을 보존한다.
 * @param zoneId 원래 순간을 보존할 표준 시간대
 * @param jobId 같은 transaction에서 만든 공통 Job ID
 * @param savedAt Clock이 공급한 접수 기록 시각
 * @return 현재 Job과 연결할 불변 원문 저장 요청
 */
fun IndustrySourcePayloadIngestCommand.toInsertCommand(
    zoneId: ZoneId,
    jobId: Long,
    savedAt: OffsetDateTime,
): IndustrySourcePayloadInsertCommand =
    IndustrySourcePayloadInsertCommand(
        source = source,
        operation = operation,
        requestKey = requestKey,
        requestParams = requestParams,
        payloadJson = payloadJson,
        fetchedAt = fetchedAt.toApplicationOffsetDateTime(zoneId),
        itemCount = payloadJson.calculateIndustryItemCount(),
        processingJobId = jobId,
        savedAt = savedAt,
        syncRunId = syncRunId,
        pageNo = pageNo,
    )

/**
 * parser가 읽은 업종 item을 업종 마스터 저장 command로 변환한다.
 * @receiver 기본 필드 검증을 통과한 한 항목
 * @return 기본 업종 필드와 분류 목록. 관계 게시는 포함하지 않는다.
 */
fun NaraIndustryMasterParsedItem.toUpsertCommand(): IndustryMasterUpsertCommand =
    IndustryMasterUpsertCommand(
        code = code,
        name = name,
        classificationCode = classificationCode,
        classificationName = classificationName,
        baseLawName = baseLawName,
        baseLawArticle = baseLawArticle,
        baseLawUrl = baseLawUrl,
        relatedRegulation = relatedRegulation,
        includedLicenseText = includedLicenseText,
        isActive = isActive,
        registeredAt = registeredAt,
        changedAt = changedAt,
        categoryCodes = categoryCodes,
    )

/**
 * 검증된 업종 item 전체에 저장된 원문의 식별자와 수집 순간을 연결한다.
 * @receiver 파서 검증이 끝난 한 원문의 item 목록
 * @param sourcePayloadId 먼저 저장한 원문 ID
 * @param sourceFetchedAt 저장 결과에 기록된 원래 수집 시각. 재전송 요청의 시각을 사용하지 않는다.
 * @return 원문 최신성을 확인해 기본 업종만 반영할 요청. 빈 목록은 저장 후보 없음이다.
 */
fun List<NaraIndustryMasterParsedItem>.toNormalizationCommand(
    sourcePayloadId: Long,
    sourceFetchedAt: OffsetDateTime,
): IndustryMasterSourcePayloadNormalizationCommand =
    IndustryMasterSourcePayloadNormalizationCommand(
        sourcePayloadId = sourcePayloadId,
        sourceFetchedAt = sourceFetchedAt,
        items =
            map { item ->
                IndustryMasterSourcePayloadNormalizationItem(
                    industry = item.toUpsertCommand(),
                    includedLicenseTextValid = item.includedLicenseTextValid,
                    inclusionRelations =
                        item.inclusionRelations.map { relation ->
                            IndustryInclusionRelationUpsertCommand(
                                sequenceNo = relation.sequenceNo,
                                sourceIndustryCode = relation.sourceIndustryCode,
                                sourceIndustryName = relation.sourceIndustryName,
                                includedIndustryCode = relation.includedIndustryCode,
                                includedIndustryName = relation.includedIndustryName,
                            )
                        },
                )
            },
    )

/**
 * 저장된 source payload 결과를 controller로 반환할 application result로 변환한다.
 * @receiver 현재 Job 상태를 연결한 원문 조회 결과
 * @param insertedCount 현재 시도에서 실제 삽입한 수. 과거 미상 중복 응답만 호환용 0이다.
 * @param updatedCount 현재 시도에서 실제 갱신한 수
 * @param skippedCount 현재 시도에서 삭제·최신성 보호로 저장하지 않은 수
 * @param duplicate 같은 불변 원문을 이미 접수했는지 여부
 * @return 처리 중 상태는 RECEIVED로 표현하는 접수 응답
 */
fun IndustrySourcePayloadResult.toIngestResult(
    insertedCount: Int = 0,
    updatedCount: Int = 0,
    skippedCount: Int = 0,
    duplicate: Boolean,
): IndustrySourcePayloadIngestResult =
    IndustrySourcePayloadIngestResult(
        sourcePayloadId = id,
        requestKey = requestKey,
        status = status,
        receivedItemCount = itemCount,
        processedItemCount = processedItemCount,
        failedItemCount = failedItemCount,
        insertedCount = insertedCount,
        updatedCount = updatedCount,
        skippedCount = skippedCount,
        duplicate = duplicate,
        processingJobId = processingJobId,
        syncRunId = syncRunId,
        pageNo = pageNo,
    )

/**
 * 나라장터 업종 API 원문에서 item 개수만 계산한다.
 *
 * 실제 item 의미 해석은 parser가 담당하고, 이 함수는 snapshot metadata용 count만 계산한다.
 */
internal fun JsonNode.calculateIndustryItemCount(): Int {
    val items =
        path("response")
            .path("body")
            .path("items")
    val item = items.path("item")

    return when {
        item.isArray -> item.size()
        item.isObject -> 1
        items.isArray -> items.size()
        else -> 0
    }
}

/**
 * OffsetDateTime의 실제 순간을 유지한 채 애플리케이션 표준 시간대 기준 OffsetDateTime으로 변환한다.
 */
private fun OffsetDateTime.toApplicationOffsetDateTime(zoneId: ZoneId): OffsetDateTime = atZoneSameInstant(zoneId).toOffsetDateTime()
