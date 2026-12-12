package kr.co.mate.mate_api.adapter.out.persistence.industry.mapper

import kr.co.mate.mate_api.application.port.out.industry.result.IndustryCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryFilterCategoryReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryMasterReadModel
import kr.co.mate.mate_api.application.port.out.industry.result.IndustrySearchItemReadModel
import kr.co.mate.mate_api.generated.jooq.tables.records.IndustriesRecord
import kr.co.mate.mate_api.generated.jooq.tables.records.IndustryCategoriesRecord
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRIES
import kr.co.mate.mate_api.generated.jooq.tables.references.INDUSTRY_CATEGORIES
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.Record
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 업종 마스터 persistence adapter에서 jOOQ record를 application read model로 바꾸는 확장 함수 모음이다.
 *
 * generated record를 adapter 밖으로 내보내지 않고, application 계층에는 저장소 구현과 무관한 read model만 전달한다.
 */
fun IndustriesRecord.toIndustryMasterReadModel(categoryCodes: List<String>): IndustryMasterReadModel =
    IndustryMasterReadModel(
        code = required(code, "저장된 업종 코드가 없습니다."),
        name = required(name, "저장된 업종명이 없습니다."),
        classificationCode = classificationCode,
        classificationName = classificationName,
        baseLawName = baseLawName,
        baseLawArticle = baseLawArticle,
        baseLawUrl = baseLawUrl,
        relatedRegulation = relatedRegulation,
        includedLicenseText = includedLicenseText,
        isActive = isActive ?: false,
        registeredAt = registeredAt.toApplicationLocalDateTime(),
        changedAt = changedAt.toApplicationLocalDateTime(),
        categoryCodes = categoryCodes,
    )

/**
 * Mate 업종 대분류 record를 application read model로 변환한다.
 */
fun IndustryCategoriesRecord.toIndustryCategoryReadModel(): IndustryCategoryReadModel =
    IndustryCategoryReadModel(
        code = required(code, "저장된 업종 대분류 코드가 없습니다."),
        name = required(name, "저장된 업종 대분류명이 없습니다."),
        displayMode = required(displayMode, "저장된 업종 대분류 노출 방식이 없습니다."),
        sortOrder = required(sortOrder, "저장된 업종 대분류 정렬 순서가 없습니다."),
        isActive = isActive ?: false,
    )

/**
 * 대분류별 업종 수를 포함한 조회 record를 application read model로 변환한다.
 */
fun Record.toIndustryFilterCategoryReadModel(): IndustryFilterCategoryReadModel =
    IndustryFilterCategoryReadModel(
        code = required(this[INDUSTRY_CATEGORIES.CODE], "저장된 업종 대분류 코드가 없습니다."),
        name = required(this[INDUSTRY_CATEGORIES.NAME], "저장된 업종 대분류명이 없습니다."),
        displayMode = required(this[INDUSTRY_CATEGORIES.DISPLAY_MODE], "저장된 업종 대분류 노출 방식이 없습니다."),
        sortOrder = required(this[INDUSTRY_CATEGORIES.SORT_ORDER], "저장된 업종 대분류 정렬 순서가 없습니다."),
        industryCount = required(this.get("industry_count", Long::class.java), "업종 대분류 count가 없습니다."),
    )

/**
 * 업종 필터 조회 record를 application read model로 변환한다.
 *
 * @receiver 조회된 활성 업종의 마스터 ID와 표시 정보
 * @param categoryCodesByIndustryId 업종 ID별로 연결된 활성 대분류 코드
 * @return 마스터 ID와 표시 정보를 보존한 업종 검색 항목
 * @throws MateException 업종 ID, 코드 또는 이름이 저장되어 있지 않은 경우
 */
fun Record.toIndustrySearchItemReadModel(categoryCodesByIndustryId: Map<Long, List<String>>): IndustrySearchItemReadModel {
    val industryId = required(this[INDUSTRIES.ID], "저장된 업종 id가 없습니다.")

    return IndustrySearchItemReadModel(
        industryId = industryId,
        code = required(this[INDUSTRIES.CODE], "저장된 업종 코드가 없습니다."),
        name = required(this[INDUSTRIES.NAME], "저장된 업종명이 없습니다."),
        classificationCode = this[INDUSTRIES.CLASSIFICATION_CODE],
        classificationName = this[INDUSTRIES.CLASSIFICATION_NAME],
        categoryCodes = categoryCodesByIndustryId[industryId].orEmpty(),
    )
}

private fun OffsetDateTime?.toApplicationLocalDateTime(): LocalDateTime? = this?.atZoneSameInstant(DEFAULT_ZONE_ID)?.toLocalDateTime()

private fun <T : Any> required(
    value: T?,
    message: String,
): T = value ?: persistenceError(message)

private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

private val DEFAULT_ZONE_ID = ZoneId.of("Asia/Seoul")
