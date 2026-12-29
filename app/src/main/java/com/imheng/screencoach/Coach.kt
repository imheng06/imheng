package com.imheng.screencoach

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import java.time.Duration
import java.util.Base64

enum class CoachMode { GAME, TASK }

enum class AnswerLanguage(val label: String, val tag: String) {
    KHMER("ខ្មែរ", "km-KH"),
    ENGLISH("English", "en-US"),
}

enum class Provider(val label: String) { GEMINI("Gemini"), CLAUDE("Claude") }

/** Prices are US dollars per million tokens. [serverFallback]: Haiku has no server-side refusal fallback. */
enum class CoachModel(
    val provider: Provider, val id: String, val inputPrice: Double, val outputPrice: Double, val serverFallback: Boolean,
) {
    GEMINI_SMART(Provider.GEMINI, "gemini-3.8-flash", 0.0, 0.0, false),
    GEMINI_FAST(Provider.GEMINI, "gemini-3.5-flash-lite", 0.0, 0.0, false),
    OPUS(Provider.CLAUDE, "claude-opus-5-6", 4.0, 20.0, true),
    SONNET(Provider.CLAUDE, "claude-sonnet-5-6", 2.0, 10.0, true),
    HAIKU(Provider.CLAUDE, "claude-haiku-5-5", 0.10, 0.50, false),
}

data class LookRequest(
    val jpeg: ByteArray,
    val mode: CoachMode,
    val goal: String,
    val language: AnswerLanguage,
    val model: CoachModel,
    val recentTips: List<String>,
    /** Null for a plain look. */
    val question: String?,
    /** Automatic looks may stay silent; when the user asked, the coach must answer. */
    val automatic: Boolean,
)

enum class Failure { AUTH, BILLING, RATE, BUSY, MODEL, NETWORK, REFUSED, OTHER }

sealed interface LookResult {
    val dollars: Double

    data class Tip(val text: String, override val dollars: Double) : LookResult
    data class Silent(override val dollars: Double) : LookResult
    data class Failed(val reason: Failure, val detail: String, override val dollars: Double = 0.0) : LookResult
}

/** Sends one screenshot to the AI and returns one piece of advice. Blocking: call off the main thread. */
interface Coach : AutoCloseable {
    fun look(request: LookRequest): LookResult

    companion object {
        fun create(provider: Provider, apiKey: String, baseUrl: String? = null): Coach = when (provider) {
            Provider.CLAUDE -> ClaudeCoach(apiKey, baseUrl)
            Provider.GEMINI -> GeminiCoach(apiKey, baseUrl ?: GeminiCoach.GOOGLE)
        }
    }
}

class ClaudeCoach(apiKey: String, baseUrl: String? = null) : Coach {
    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofSeconds(60))
        .maxRetries(1)
        .apply { if (baseUrl != null) baseUrl(baseUrl) }
        .build()

    override fun look(request: LookRequest): LookResult = try {
        val message = client.beta().messages().create(params(request))
        val usage = message.usage()
        val dollars = cost(request.model, usage.inputTokens(), usage.outputTokens())
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n").trim()
        when {
            message.stopReason().orElse(null) == BetaStopReason.REFUSAL ->
                LookResult.Failed(Failure.REFUSED, "refusal", dollars)
            else -> Prompts.read(text, dollars)
        }
    } catch (e: AnthropicServiceException) {
        LookResult.Failed(classify(e.statusCode(), e.message.orEmpty()), "HTTP ${e.statusCode()}")
    } catch (e: AnthropicIoException) {
        LookResult.Failed(Failure.NETWORK, e.javaClass.simpleName)
    } catch (e: RuntimeException) {
        LookResult.Failed(Failure.OTHER, e.message ?: e.javaClass.simpleName)
    }

    override fun close() = client.close()

    companion object {
        internal fun params(r: LookRequest): MessageCreateParams {
            val image = BetaImageBlockParam.builder().source(
                BetaBase64ImageSource.builder()
                    .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                    .data(Base64.getEncoder().encodeToString(r.jpeg))
                    .build(),
            ).build()
            val text = BetaTextBlockParam.builder().text(Prompts.user(r)).build()
            return MessageCreateParams.builder()
                .model(r.model.id)
                .maxTokens(8000L)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
                .system(Prompts.system(r.mode, r.language))
                .addUserMessageOfContentBlockParams(
                    listOf(BetaContentBlockParam.ofImage(image), BetaContentBlockParam.ofText(text)),
                )
                .apply {
                    if (r.model.serverFallback) {
                        addBeta("server-side-fallback-2026-07-01")
                        fallbacksDefault()
                    }
                }
                .build()
        }

        internal fun cost(model: CoachModel, input: Long, output: Long): Double =
            (input * model.inputPrice + output * model.outputPrice) / 1_000_000

        internal fun classify(status: Int, message: String): Failure = when {
            status == 402 || message.contains("credit balance", ignoreCase = true) -> Failure.BILLING
            status == 401 || status == 403 -> Failure.AUTH
            status == 429 -> Failure.RATE
            status == 404 -> Failure.MODEL
            status >= 500 -> Failure.BUSY
            else -> Failure.OTHER
        }
    }
}
