package com.finapp.config

import com.fasterxml.jackson.core.JsonGenerator
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.JsonDeserializer
import com.fasterxml.jackson.databind.JsonSerializer
import com.fasterxml.jackson.databind.Module
import com.fasterxml.jackson.databind.SerializerProvider
import com.fasterxml.jackson.databind.module.SimpleModule
import java.math.BigDecimal
import java.math.RoundingMode
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.config.annotation.CorsRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebConfig : WebMvcConfigurer {
    override fun addCorsMappings(registry: CorsRegistry) {
        registry
            .addMapping("/api/**")
            .allowedOriginPatterns("*")
            .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS", "HEAD")
            .allowedHeaders("*")
            .maxAge(CORS_MAX_AGE_SECONDS)
    }

    @Bean
    fun moneyJacksonModule(): Module = SimpleModule("FinAppMoneyModule").apply {
        addSerializer(BigDecimal::class.java, MoneyBigDecimalSerializer())
        addDeserializer(BigDecimal::class.java, MoneyBigDecimalDeserializer())
    }

    companion object {
        private const val MONEY_SCALE = 2
        private const val CORS_MAX_AGE_SECONDS = 3600L
    }

    private class MoneyBigDecimalSerializer : JsonSerializer<BigDecimal>() {
        override fun serialize(value: BigDecimal, gen: JsonGenerator, serializers: SerializerProvider) {
            gen.writeString(value.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString())
        }
    }

    private class MoneyBigDecimalDeserializer : JsonDeserializer<BigDecimal>() {
        override fun deserialize(p: JsonParser, ctxt: DeserializationContext): BigDecimal {
            if (p.currentToken != JsonToken.VALUE_STRING) {
                return ctxt.handleUnexpectedToken(BigDecimal::class.java, p) as BigDecimal
            }
            val raw = p.text.trim()
            if (raw.isEmpty()) {
                throw ctxt.weirdStringException(raw, BigDecimal::class.java, "Amount must not be blank")
            }
            val parsed =
                try {
                    BigDecimal(raw)
                } catch (ex: NumberFormatException) {
                    val weird = ctxt.weirdStringException(raw, BigDecimal::class.java, "Invalid decimal amount")
                    weird.initCause(ex)
                    throw weird
                }
            if (parsed.stripTrailingZeros().scale() > MONEY_SCALE) {
                throw ctxt.weirdStringException(
                    raw,
                    BigDecimal::class.java,
                    "Amount must have at most 2 decimal places"
                )
            }
            return parsed.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
        }
    }
}
