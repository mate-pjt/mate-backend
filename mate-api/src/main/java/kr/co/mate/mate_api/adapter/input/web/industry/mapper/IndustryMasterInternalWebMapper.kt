package kr.co.mate.mate_api.adapter.input.web.industry.mapper

import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustryMasterBulkUpsertItemRequest
import kr.co.mate.mate_api.adapter.input.web.industry.request.IndustryMasterBulkUpsertRequest
import kr.co.mate.mate_api.adapter.input.web.industry.response.IndustryMasterBulkUpsertResponse
import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult

private const val DEFAULT_CATEGORY_CODE = "ETC"

/**
 * 업종 마스터 internal web DTO를 application command로 변환한다.
 *
 * web adapter의 request 모양이 application service 계약으로 새지 않도록 이 파일에서 변환을 끝낸다.
 */
fun IndustryMasterBulkUpsertRequest.toCommands(): List<IndustryMasterUpsertCommand> = items.map { it.toCommand() }

/**
 * 업종 마스터 저장 결과를 Airflow가 이해할 수 있는 HTTP response DTO로 변환한다.
 */
fun IndustryMasterUpsertResult.toResponse(request: IndustryMasterBulkUpsertRequest): IndustryMasterBulkUpsertResponse =
    IndustryMasterBulkUpsertResponse(
        requestKey = request.requestKey,
        receivedCount = request.items.size,
        insertedCount = insertedCount,
        updatedCount = updatedCount,
        skippedCount = skippedDeletedCount,
    )

/**
 * request item 하나를 업종 마스터 저장 command로 변환한다.
 *
 * Mate 대분류 코드가 비어 있으면 운영 검토가 필요한 기본 분류인 ETC로 보정한다.
 */
private fun IndustryMasterBulkUpsertItemRequest.toCommand(): IndustryMasterUpsertCommand =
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
        isActive = active,
        registeredAt = registeredAt,
        changedAt = changedAt,
        categoryCodes = categoryCodes.ifEmpty { listOf(DEFAULT_CATEGORY_CODE) },
    )
