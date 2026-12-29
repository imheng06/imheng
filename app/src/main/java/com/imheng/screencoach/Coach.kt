package com.imheng.screencoach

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

/** Prices are US dollars per million tokens. */
enum class CoachModel(val id: String, val inputPrice: Double, val outputPrice: Double) {
    /** Answers when the user asks. */
    BEST("claude-opus-5-6", 4.0, 20.0),

    /** For the many automatic looks: fast, and costs 40 times less. */
    SMALL("claude-haiku-5-5", 0.10, 0.50),
}

class LookRequest(
    val jpeg: ByteArray,
    /** What the user says they are doing. May be blank. */
    val goal: String,
    val inKhmer: Boolean,
    val recentTips: List<String>,
    /** Null for a plain look. */
    val question: String?,
    /** Automatic looks may stay silent; when the user asked, Claude must answer. */
    val automatic: Boolean,
)

enum class Failure { KEY, CREDIT, LIMIT, BUSY, NETWORK, REFUSED, OTHER }

sealed interface LookResult {
    val dollars: Double

    data class Tip(val text: String, override val dollars: Double) : LookResult
    data class Silent(override val dollars: Double) : LookResult
    data class Failed(val reason: Failure, val detail: String = "", override val dollars: Double = 0.0) : LookResult
}

/** Talks to Claude with the user's own key. Everything here is blocking: call it off the main thread. */
class Coach(private val apiKey: String, private val baseUrl: String? = testBaseUrl) {
    // Created on first use, because it is too slow for the main thread.
    private val client by lazy {
        AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .timeout(Duration.ofSeconds(60))
            .maxRetries(1)
            .apply { if (baseUrl != null) baseUrl(baseUrl) }
            .build()
    }

    /** Sends a tiny question to find out whether the key works and has credit. Null means all is well. */
    fun check(): LookResult.Failed? = try {
        val hello = MessageCreateParams.builder().model(CoachModel.SMALL.id).maxTokens(64L).addUserMessage("Say hi")
        client.beta().messages().create(hello.build())
        null
    } catch (e: RuntimeException) {
        failed(e)
    }

    /** Sends one screenshot and returns one piece of advice. */
    fun look(request: LookRequest): LookResult = try {
        val model = if (request.automatic) CoachModel.SMALL else CoachModel.BEST
        val message = client.beta().messages().create(params(model, request))
        val dollars = message.usage().let {
            (it.inputTokens() * model.inputPrice + it.outputTokens() * model.outputPrice) / 1_000_000
        }
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n").trim()
        when {
            message.stopReason().orElse(null) == BetaStopReason.REFUSAL ->
                LookResult.Failed(Failure.REFUSED, dollars = dollars)
            text.isEmpty() -> LookResult.Failed(Failure.OTHER, "empty answer", dollars)
            text.trim('.', ' ', '*') == Prompts.SILENT -> LookResult.Silent(dollars)
            else -> LookResult.Tip(text, dollars)
        }
    } catch (e: RuntimeException) {
        failed(e)
    }

    private fun params(model: CoachModel, r: LookRequest): MessageCreateParams {
        val image = BetaImageBlockParam.builder().source(
            BetaBase64ImageSource.builder()
                .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                .data(Base64.getEncoder().encodeToString(r.jpeg))
                .build(),
        ).build()
        val text = BetaTextBlockParam.builder().text(Prompts.user(r)).build()
        val builder = MessageCreateParams.builder()
            .model(model.id)
            .maxTokens(8000L)
            // A player cannot wait for long thinking.
            .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
            .system(Prompts.system(r.inKhmer))
            .addUserMessageOfContentBlockParams(
                listOf(BetaContentBlockParam.ofImage(image), BetaContentBlockParam.ofText(text)),
            )
        // If Opus wrongly declines a harmless screen, another Claude model answers. Haiku does not support this.
        if (model == CoachModel.BEST) builder.addBeta("server-side-fallback-2026-07-01").fallbacksDefault()
        return builder.build()
    }

    private fun failed(e: RuntimeException) = when (e) {
        is AnthropicServiceException ->
            LookResult.Failed(classify(e), "${e.statusCode()} ${e.apiMessage().orElse("").take(200)}".trim())
        is AnthropicIoException -> LookResult.Failed(Failure.NETWORK)
        else -> LookResult.Failed(Failure.OTHER, e.message ?: e.javaClass.simpleName)
    }

    private fun classify(e: AnthropicServiceException): Failure = when {
        e.statusCode() == 402 || e.apiMessage().orElse("").contains("credit balance", ignoreCase = true) ||
            // The monthly spending limit is reported as 429, like asking too fast.
            e.errorCode().orElse("") == "enforced_spend_limit_reached" -> Failure.CREDIT
        e.statusCode() == 401 -> Failure.KEY
        e.statusCode() == 429 -> Failure.LIMIT
        e.statusCode() >= 500 -> Failure.BUSY
        else -> Failure.OTHER
    }

    companion object {
        /** Set only by the on-device test, to use a fake Claude. */
        @Volatile internal var testBaseUrl: String? = null

        fun looksLikeKey(text: String) =
            text.startsWith("sk-ant-") && text.length >= 20 && text.all { it.code in 33..126 }
    }
}
