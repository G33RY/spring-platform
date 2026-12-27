package com.g33ry.platform.web.json

import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.JsonNode
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.ValueSerializer
import tools.jackson.databind.module.SimpleModule

/**
 * Reads and writes [Money] as `{"amount":"10.00","currency":"EUR"}`. The amount is a JSON
 * string holding the exact `BigDecimal` text (never a JSON number, which a client may
 * parse as a binary float) and the currency is the alphabetic code.
 *
 * Reading accepts only that shape: a numeric `amount`, a missing field, an amount that
 * is not a decimal, or a code [CurrencyCode] does not know is reported as a Jackson
 * input mismatch, which `FrameworkExceptionHandler` renders as `400 request.malformed`.
 *
 * Not registered by default: the recommended way to put [Money] on the wire is an
 * explicit DTO per API type. To use this module everywhere Boot's `JsonMapper` writes a
 * [Money], declare it as a bean (Boot adds every `JacksonModule` bean); for one mapper,
 * `JsonMapper.builder().addModule(MoneyJacksonModule())`. Opting in globally also changes
 * the JSON of every [Money] in data you serialize with that mapper and store or hash.
 */
class MoneyJacksonModule : SimpleModule("platform-money") {
    init {
        addSerializer(Money::class.java, MoneySerializer)
        addDeserializer(Money::class.java, MoneyDeserializer)
    }

    private object MoneySerializer : ValueSerializer<Money>() {
        override fun serialize(
            value: Money,
            gen: JsonGenerator,
            ctxt: SerializationContext,
        ) {
            gen.writeStartObject()
            gen.writeStringProperty(AMOUNT, value.amount.toPlainString())
            gen.writeStringProperty(CURRENCY, value.currency.code)
            gen.writeEndObject()
        }
    }

    private object MoneyDeserializer : ValueDeserializer<Money>() {
        override fun deserialize(
            p: JsonParser,
            ctxt: DeserializationContext,
        ): Money {
            val node = ctxt.readTree(p)
            val amountText = node.stringField(AMOUNT, ctxt)
            val code = node.stringField(CURRENCY, ctxt)
            val amount =
                amountText.toBigDecimalOrNull()
                    ?: ctxt.reportInputMismatch(this, "Money amount is not a decimal number: %s", amountText)
            val currency =
                CurrencyCode.ofOrNull(code)
                    ?: ctxt.reportInputMismatch(this, "Unknown currency: %s", code)
            return Money(amount, currency)
        }

        private fun JsonNode.stringField(
            name: String,
            ctxt: DeserializationContext,
        ): String {
            val field = get(name)
            return if (field != null && field.isString) {
                field.stringValue()
            } else {
                ctxt.reportInputMismatch(this@MoneyDeserializer, "Money needs a string \"%s\" property", name)
            }
        }
    }

    private companion object {
        const val AMOUNT = "amount"
        const val CURRENCY = "currency"
    }
}
