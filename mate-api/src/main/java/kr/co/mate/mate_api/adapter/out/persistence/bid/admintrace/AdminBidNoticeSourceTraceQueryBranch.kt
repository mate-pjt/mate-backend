package kr.co.mate.mate_api.adapter.out.persistence.bid.admintrace

import org.jooq.Record
import org.jooq.Select

/** operation별 공고 연결 규칙을 동일한 trace projection으로 만든다. */
internal fun interface AdminBidNoticeSourceTraceQueryBranch {
    fun select(bidNoticeId: Long): Select<out Record>
}

internal object AdminBidNoticeTraceFields {
    const val OPERATION = "operation"
    const val SOURCE_ENDPOINT = "source_endpoint"
    const val SOURCE_PAYLOAD_ID = "source_payload_id"
    const val PROCESSING_JOB_ID = "processing_job_id"
    const val COLLECTION_RUN_ID = "collection_run_id"
    const val PAYLOAD_COLLECTION_RUN_ID = "payload_collection_run_id"
    const val PAYLOAD_OPERATION = "payload_operation"
    const val JOB_OPERATION = "job_operation"
    const val REQUEST_KEY = "request_key"
    const val JOB_STATUS = "job_status"
    const val ATTEMPT_COUNT = "attempt_count"
    const val ITEM_COUNT = "item_count"
    const val SUCCEEDED_COUNT = "succeeded_count"
    const val FAILED_COUNT = "failed_count"
    const val EXCLUDED_COUNT = "excluded_count"
    const val FETCHED_AT = "fetched_at"
    const val UPDATED_AT = "updated_at"
}
