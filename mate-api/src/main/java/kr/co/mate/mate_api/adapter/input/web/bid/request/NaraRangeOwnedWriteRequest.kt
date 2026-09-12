package kr.co.mate.mate_api.adapter.input.web.bid.request

/** 기존 unbound target POST의 본문 생략을 보존하면서 bound 원래 소유권만 전달한다. */
data class NaraRangeOwnedWriteRequest(
    val rangeOwnership: NaraRangeSourceOwnershipRequest? = null,
)
