package kr.co.mate.mate_api.domain.bid.entity

class Region(
    val code: String,
    val name: String,
    val depth: Int,
    val parent: Region? = null,
)
