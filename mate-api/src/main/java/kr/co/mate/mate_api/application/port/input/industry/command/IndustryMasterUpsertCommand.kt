package kr.co.mate.mate_api.application.port.input.industry.command

import java.time.LocalDateTime

/**
 * 업종 마스터를 저장할 때 외부 수집 흐름에서 application service로 전달하는 요청 값이다.
 *
 * 나라장터 업종 및 근거법규서비스의 업종 정보를 Mate 내부 저장 형식으로 옮긴 값이며,
 * controller DTO나 나라장터 원본 response DTO를 그대로 사용하지 않기 위해 둔다.
 */
data class IndustryMasterUpsertCommand(
    /** 나라장터 indstrytyCd이며 Mate 업종 매칭의 기준값이다. */
    val code: String,
    /** 사용자에게 보여주는 업종명이다. */
    val name: String,
    /** 나라장터 공식 업종분류 코드다. Mate 화면용 대분류 코드가 아니다. */
    val classificationCode: String?,
    /** 나라장터 공식 업종분류명이다. Mate 화면용 대분류명이 아니다. */
    val classificationName: String?,
    val baseLawName: String?,
    val baseLawArticle: String?,
    val baseLawUrl: String?,
    val relatedRegulation: String?,
    val includedLicenseText: String?,
    val isActive: Boolean,
    /** 나라장터 기준 업종 등록 일시다. Mate DB row 생성 일시와 의미가 다르다. */
    val registeredAt: LocalDateTime?,
    /** 나라장터 기준 업종 변경 일시다. Mate DB row 수정 일시와 의미가 다르다. */
    val changedAt: LocalDateTime?,
    /** Mate 화면용 대분류 코드 목록이다. 한 업종이 여러 대분류에 노출될 수 있으므로 list로 받는다. */
    val categoryCodes: List<String> = emptyList(),
)
