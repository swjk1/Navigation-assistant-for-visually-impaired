package com.navassist.sim.advice.baselines

import com.navassist.sim.advice.OpenAiClient
import com.navassist.sim.bench.ModelUsage
import com.navassist.sim.foxglove.MiniJson

/**
 * One planner's questions to the model, counted per trip. The model first states the pattern it sees, then
 * chooses from a closed list: a malformed or invented answer never becomes a movement, and is counted.
 */
internal class ModelAsker(private val client: OpenAiClient) {
    /** Costs are what the questions are worth at the configured prices, whether or not a reply was cached. */
    var usage = ModelUsage()
        private set

    fun reset() {
        usage = ModelUsage()
    }

    fun choose(prompt: String, choices: List<String>): String? {
        if (choices.isEmpty()) return null
        val schema = mapOf(
            "type" to "object",
            "properties" to mapOf(
                "pattern" to mapOf("type" to "string", "description" to "What the numbers read so far show, in at most 25 words"),
                "choice" to mapOf("type" to "string", "enum" to choices),
            ),
            "required" to listOf("pattern", "choice"),
            "additionalProperties" to false,
        )
        val choice = client.respond(prompt, "baseline_choice", schema)?.let { parseChoice(it, choices) }
        val used = client.lastUsed()
        usage += ModelUsage(
            calls = 1, cacheHits = if (used?.cached == true) 1 else 0, failures = if (choice == null) 1 else 0,
            inputTokens = used?.inputTokens ?: 0, outputTokens = used?.outputTokens ?: 0, costUsd = used?.costUsd ?: 0.0,
        )
        return choice
    }
}

internal fun parseChoice(reply: String, choices: List<String>): String? = runCatching {
    (MiniJson.parse(reply) as? Map<*, *>)?.get("choice") as? String
}.getOrNull()?.takeIf { it in choices }
