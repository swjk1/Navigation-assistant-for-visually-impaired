package com.navassist.sim.advice.baselines

import com.navassist.sim.advice.OpenAiClient
import com.navassist.sim.foxglove.MiniJson

/** A closed choice keeps malformed or invented model answers from becoming navigation actions. */
internal fun modelChoice(client: OpenAiClient, prompt: String, choices: List<String>): String? {
    if (choices.isEmpty()) return null
    val schema = mapOf(
        "type" to "object",
        "properties" to mapOf("choice" to mapOf("type" to "string", "enum" to choices)),
        "required" to listOf("choice"),
        "additionalProperties" to false,
    )
    val reply = client.respond(prompt, "baseline_choice", schema) ?: return null
    return parseChoice(reply, choices)
}

internal fun parseChoice(reply: String, choices: List<String>): String? = runCatching {
    (MiniJson.parse(reply) as? Map<*, *>)?.get("choice") as? String
}.getOrNull()?.takeIf { it in choices }
