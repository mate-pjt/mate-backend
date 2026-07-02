package kr.co.mate.mate_api.domain.industry.entity

/**
 * Mate에서 사용하는 업종 도메인 모델이다.
 *
 * code는 나라장터 업종 코드이며 회사 보유 업종과 공고 요구 업종을 비교할 때 사용하는 기준값이다.
 * name은 사용자에게 보여주는 업종명이다.
 */
class Industry(
    val code: String,
    val name: String,
)
