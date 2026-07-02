package kr.co.mate.mate_api.application.port.out.industry.result

/**
 * DB에서 조회한 Mate 업종 대분류를 application service로 돌려줄 때 사용하는 read model이다.
 *
 * jOOQ record를 service 밖으로 노출하지 않기 위해 persistence adapter가 이 타입으로 변환한다.
 */
data class IndustryCategoryReadModel(
    val code: String,
    val name: String,
    val displayMode: String,
    val sortOrder: Int,
    val isActive: Boolean,
)
