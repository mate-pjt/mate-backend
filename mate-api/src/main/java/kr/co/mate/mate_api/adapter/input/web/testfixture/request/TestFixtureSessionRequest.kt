package kr.co.mate.mate_api.adapter.input.web.testfixture.request

import io.swagger.v3.oas.annotations.media.Schema

/** 로그인할 테스트 계정 키다. */
class TestFixtureSessionRequest(
    @field:Schema(description = "테스트 계정 키", allowableValues = ["T1", "T2", "T3"], example = "T1")
    val accountKey: String? = null,
)
