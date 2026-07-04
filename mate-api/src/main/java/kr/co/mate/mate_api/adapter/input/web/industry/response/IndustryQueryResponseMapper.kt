package kr.co.mate.mate_api.adapter.input.web.industry.response

import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryListResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchItemResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchResult

/**
 * 업종 필터 조회 use case 결과를 HTTP response DTO로 바꾼다.
 *
 * Controller가 `CommonResponse.success(...)`에 담기 직전에 사용한다.
 */
fun IndustryFilterCategoryListResult.toResponse(): IndustryCategoryListResponse =
    IndustryCategoryListResponse(
        categories = categories.map { it.toResponse() },
    )

/**
 * application 대분류 result를 HTTP response DTO로 변환한다.
 */
fun IndustryFilterCategoryResult.toResponse(): IndustryCategoryResponse =
    IndustryCategoryResponse(
        code = code,
        name = name,
        displayMode = displayMode,
        sortOrder = sortOrder,
        industryCount = industryCount,
    )

/**
 * application 업종 검색 result를 HTTP response DTO로 변환한다.
 */
fun IndustrySearchResult.toResponse(): IndustrySearchResponse =
    IndustrySearchResponse(
        items = items.map { it.toResponse() },
        totalCount = totalCount,
    )

/**
 * application 업종 검색 item을 HTTP response DTO로 변환한다.
 */
fun IndustrySearchItemResult.toResponse(): IndustryResponse =
    IndustryResponse(
        code = code,
        name = name,
        classificationCode = classificationCode,
        classificationName = classificationName,
        categoryCodes = categoryCodes,
    )
