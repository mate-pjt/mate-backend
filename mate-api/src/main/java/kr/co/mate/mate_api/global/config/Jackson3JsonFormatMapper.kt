package kr.co.mate.mate_api.global.config

import org.hibernate.type.format.AbstractJsonFormatMapper
import tools.jackson.databind.json.JsonMapper
import java.lang.reflect.Type

class Jackson3JsonFormatMapper(
    private val jsonMapper: JsonMapper,
) : AbstractJsonFormatMapper() {
    override fun <T : Any?> toString(
        value: T,
        type: Type,
    ): String =
        jsonMapper
            .writerFor(jsonMapper.constructType(type))
            .writeValueAsString(value)

    override fun <T : Any?> fromString(
        charSequence: CharSequence,
        type: Type,
    ): T =
        jsonMapper.readValue(
            charSequence.toString(),
            jsonMapper.constructType(type),
        )
}
