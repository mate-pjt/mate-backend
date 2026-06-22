package kr.co.mate.mate_api.domain.company.entity

class Industry(
    val name: String,
    val parent: Industry? = null,
)
