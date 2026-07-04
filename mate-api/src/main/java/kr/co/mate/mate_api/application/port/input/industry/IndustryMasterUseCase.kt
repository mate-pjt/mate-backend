package kr.co.mate.mate_api.application.port.input.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryMasterUpsertCommand
import kr.co.mate.mate_api.application.port.input.industry.query.IndustrySearchQuery
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryCategoryResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryFilterCategoryListResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustryMasterUpsertResult
import kr.co.mate.mate_api.application.port.input.industry.result.IndustrySearchResult

/**
 * 업종 마스터 저장과 조회를 담당하는 application 진입점이다.
 *
 * 업종 마스터는 나라장터 업종 코드를 기준으로 회사 보유 업종과 공고 요구 업종을
 * 같은 기준에서 비교하기 위한 기준 데이터다.
 */
interface IndustryMasterUseCase {
    /**
     * 업종 마스터 목록을 bulk로 저장하거나 갱신한다.
     *
     * 나라장터 업종 마스터는 목록 단위로 재수집되므로 단건보다 bulk 저장을 기본 흐름으로 사용한다.
     */
    fun upsertAll(commands: List<IndustryMasterUpsertCommand>): IndustryMasterUpsertResult

    /**
     * 업종 하나를 저장하거나 갱신한다.
     *
     * 내부적으로 bulk 저장 흐름을 그대로 사용해 단건과 다건 저장 정책이 달라지지 않게 한다.
     */
    fun upsert(command: IndustryMasterUpsertCommand): IndustryMasterUpsertResult

    /**
     * 업종 코드로 업종 마스터를 조회한다.
     *
     * code는 나라장터 indstrytyCd이며 Mate 업종 매칭의 기준값이다.
     */
    fun getIndustryByCode(code: String): IndustryMasterResult?

    /**
     * Mate 화면용 업종 대분류 목록을 조회한다.
     *
     * 대분류는 나라장터 공식 업종분류가 아니라 Mate가 정의한 UX용 분류다.
     */
    fun getCategories(): List<IndustryCategoryResult>

    /**
     * 사용자 업종 필터 화면에 보여줄 Mate 대분류 목록과 대분류별 업종 수를 조회한다.
     */
    fun getFilterCategories(): IndustryFilterCategoryListResult

    /**
     * 사용자 업종 필터 화면에 보여줄 업종 목록을 조회한다.
     *
     * categoryCode가 없으면 화면의 `전체` 선택으로 보고 전체 active 업종을 가나다순으로 반환한다.
     */
    fun searchIndustries(query: IndustrySearchQuery): IndustrySearchResult
}
