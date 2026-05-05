package kr.co.mate.mate_api.global.client.nara.dto

data class NaraApiResponse<T>(
    val response: Response<T>?,
) {
    data class Response<T>(
        val header: Header?,
        val body: Body<T>?,
    )

    data class Header(
        val resultCode: String?,
        val resultMsg: String?,
    ) {
        fun isSuccess(): Boolean = "00" == resultCode
    }

    data class Body<T>(
        val items: List<T>?,
        val numOfRows: Int,
        val pageNo: Int,
        val totalCount: Int,
    )
}
