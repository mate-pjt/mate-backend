package kr.co.mate.mate_api.application.port.input.industry.sync

import tools.jackson.databind.JsonNode

/** 실제 수집 실행의 불변 FULL 조건. snapshotDate나 호출자가 정한 baseline은 받지 않는다. */
data class IndustryMasterSyncRunCommand(
    val producerRunKey: String,
    val scope: String,
    val firstPageNo: Int,
    val numOfRows: Int,
    val source: String,
    val operation: String,
    val requestParams: JsonNode,
)
