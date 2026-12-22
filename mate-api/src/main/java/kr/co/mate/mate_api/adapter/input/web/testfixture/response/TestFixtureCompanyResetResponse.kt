package kr.co.mate.mate_api.adapter.input.web.testfixture.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.testfixture.TestFixtureCompanyResetResult

/** 테스트 회사 초기화로 지운 데이터의 양을 시험하는 사람에게 보여 주는 응답이다. */
data class TestFixtureCompanyResetResponse(
    @field:Schema(description = "지운 회사 수. 이미 초기화된 상태면 0", example = "1")
    val deletedCompanyCount: Int,
    @field:Schema(description = "모든 테이블에서 지운 행 수의 합", example = "9")
    val deletedRowCount: Int,
    @field:Schema(description = "테이블별 삭제 건수. 지운 행이 없는 테이블은 빠진다.")
    val deletedRows: List<TestFixtureDeletedRowsResponse>,
)

/** 한 테이블에서 지운 행 수다. */
data class TestFixtureDeletedRowsResponse(
    @field:Schema(description = "DB 테이블 이름", example = "companies")
    val table: String,
    @field:Schema(description = "지운 행 수", example = "1")
    val count: Int,
)

/** use case 결과를 HTTP 응답 모양으로 옮긴다. */
fun TestFixtureCompanyResetResult.toResponse(): TestFixtureCompanyResetResponse =
    TestFixtureCompanyResetResponse(
        deletedCompanyCount = deletedCompanyCount,
        deletedRowCount = deletedRowCount,
        deletedRows = deletedRowsByTable.map { TestFixtureDeletedRowsResponse(it.table, it.count) },
    )
