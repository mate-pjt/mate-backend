package kr.co.mate.mate_api.global.validation

import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import tools.jackson.databind.JsonNode

class JsonObjectValidator : ConstraintValidator<JsonObject, JsonNode?> {
    override fun isValid(
        value: JsonNode?,
        context: ConstraintValidatorContext,
    ): Boolean = value != null && !value.isNull && value.isObject
}
