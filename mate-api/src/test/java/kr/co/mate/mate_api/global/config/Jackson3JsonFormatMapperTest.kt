package kr.co.mate.mate_api.global.config

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.hibernate.type.descriptor.WrapperOptions
import org.hibernate.type.descriptor.java.JavaType
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class Jackson3JsonFormatMapperTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val formatMapper = Jackson3JsonFormatMapper(jsonMapper)
    private val wrapperOptions = mock(WrapperOptions::class.java)

    @DisplayName("중첩 JsonNode를 JSON 문자열로 직렬화한다")
    @Test
    fun toString_nestedJsonNode_serializesStructure() {
        val original = jsonMapper.readTree("""{"a":1,"items":[1,2]}""")
        val javaType = jsonNodeJavaType()

        val serialized = formatMapper.toString(original, javaType, wrapperOptions)
        val serializedJson = jsonMapper.readTree(serialized)

        assertThat(serializedJson).isEqualTo(original)
        assertThat(serializedJson["a"].asInt()).isEqualTo(1)
        assertThat(serializedJson["items"][1].asInt()).isEqualTo(2)
    }

    @DisplayName("중첩 JSON 문자열을 JsonNode로 복원한다")
    @Test
    fun fromString_nestedJson_restoresStructure() {
        val javaType = jsonNodeJavaType()

        val restored =
            formatMapper.fromString(
                """{"page":1,"items":[{"id":10}]}""",
                javaType,
                wrapperOptions,
            )

        assertThat(restored["page"].asInt()).isEqualTo(1)
        assertThat(restored["items"][0]["id"].asInt()).isEqualTo(10)
    }

    @DisplayName("손상된 JSON 문자열은 parsing 예외를 발생시킨다")
    @Test
    fun fromString_malformedJson_throwsJacksonException() {
        val javaType = jsonNodeJavaType()

        assertThatThrownBy {
            formatMapper.fromString<JsonNode>("""{"items":[1,}""", javaType, wrapperOptions)
        }.isInstanceOf(JacksonException::class.java)
    }

    private fun jsonNodeJavaType(): JavaType<JsonNode> {
        @Suppress("UNCHECKED_CAST")
        val javaType = mock(JavaType::class.java) as JavaType<JsonNode>
        `when`(javaType.javaType).thenReturn(JsonNode::class.java)
        return javaType
    }
}
