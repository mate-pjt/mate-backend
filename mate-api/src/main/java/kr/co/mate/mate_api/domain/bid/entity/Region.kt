package kr.co.mate.mate_api.domain.bid.entity

import java.time.LocalDate

/**
 * 참가가능지역 매칭과 필터에 사용하는 지역 마스터다.
 *
 * 현재 지역뿐 아니라 과거/폐지 지역도 같은 테이블에 저장한다.
 * isActive는 필터에 노출할 현재 지역인지 나타내며, 과거 공고 원문 매칭에는 false 지역도 사용할 수 있다.
 */
class Region(
    val code: String,
    val name: String,
    val depth: Int,
    val parent: Region? = null,
    val fullName: String = parent?.let { "${it.fullName} $name" } ?: name,
    val isActive: Boolean = true,
    val validFrom: LocalDate? = null,
    val validTo: LocalDate? = null,
    val source: String? = null,
    val sourceDetail: String? = null,
    val sourceFile: String? = null,
)
