package com.examhelper.shua.data.generate

/** DeepSeek token 估算价（元 / 百万 token）。 */
object Cost {
    fun yuan(
        cacheHitTokens: Long,
        cacheMissTokens: Long,
        outputTokens: Long,
        model: String?,
        timestampMs: Long = System.currentTimeMillis()
    ): Double? {
        val name = model?.trim()?.lowercase().orEmpty()
        if (name.isEmpty()) return null
        val reasoner = name.contains("reasoner") || name.contains("r1")
        val chat = name.contains("deepseek") && (name.contains("chat") || name.contains("v3") || reasoner)
        if (!chat) return null
        val hitPrice = if (reasoner) 1.0 else 0.5
        val missPrice = if (reasoner) 4.0 else 2.0
        val outputPrice = if (reasoner) 16.0 else 8.0
        return (cacheHitTokens * hitPrice +
            cacheMissTokens * missPrice +
            outputTokens * outputPrice) / 1_000_000.0
    }
}