package kr.co.mate.mate_api.domain.common.vo

import jakarta.persistence.Column
import jakarta.persistence.Embeddable

@Embeddable
class Address(
    @Column(length = 10)
    val zipCode: String? = null,
    @Column(length = 255)
    val baseAddress: String? = null,
    @Column(length = 255)
    val detailAddress: String? = null,
)
