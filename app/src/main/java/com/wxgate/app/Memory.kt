package com.wxgate.app

/**
 * 长期记忆。
 *
 * 以前的版本是「让模型把最近聊的东西总结一下」—— 结果必然是一份流水账：
 * 「对方问过我在干嘛」「对方说他今天加班」。这种东西除了占 token 没有任何用。
 *
 * 现在只记**能长期成立的事实**，而且强制分成六个固定栏目，每栏一句话：
 *
 *   称呼 / 身份 / 在做的事 / 喜欢 / 不喜欢 / 约定
 *
 * 模型只负责填写，栏目本身是写死的；填不出来就留空。这样出来的一定是
 * 「对方：男朋友，叫阿哲，在做跨境电商，喜欢清淡的菜，讨厌被催」
 * 而不是「对方 11:26 说你好，11:31 问我吃了吗」。
 */
object Memory {

    /** 一栏一行，六行封顶，160 字足够；多了就是又开始记流水账 */
    private const val MAX_CHARS = 500
    private const val MIN_GAP_MS = 5 * 60_000L
    private const val SYSTEM = "你只做信息整理，不聊天，不编造。"

    val KEYS = listOf("称呼", "身份", "在做的事", "喜欢", "不喜欢", "约定", "注意")

    fun shouldRefresh(p: Prefs): Boolean =
        p.memoryAuto && System.currentTimeMillis() - p.memoryAt > MIN_GAP_MS

    /** 立刻整理一次（界面上「现在整理」按钮用） */
    fun refreshNow(p: Prefs, transcript: List<ApiClient.Msg>): Boolean =
        refresh(p, transcript, force = true)

    fun refresh(p: Prefs, transcript: List<ApiClient.Msg>, force: Boolean = false): Boolean {
        if (transcript.isEmpty()) return false
        if (!force && !p.memoryAuto) return false
        val old = p.memory.trim().ifBlank { "（空）" }
        val convo = transcript.joinToString("\n") {
            (if (it.role == "assistant") "我" else "对方") + "：" + it.content
        }.take(2400)

        val ask = """
            下面是一份「关于对方这个人」的档案，和刚才的聊天记录。
            请把档案更新到最新，只填这六个栏目，没有把握的留空。

            已有档案：
            $old

            刚才的聊天：
            $convo

            规则（很重要）：
            - 只写能长期成立的事实：他是谁、在做什么、喜欢什么、讨厌什么、和我约定了什么。
            - 绝对不要写聊天过程：「他问我在干嘛」「我说了晚安」这类一律不要。
            - 不要写时间、不要写「对方说」、不要写情绪起伏、不要复述对话。
            - 每条一句话，20 字以内；同一条里不要塞两件事。
            - 已知的仍然成立就保留，过时或矛盾的用新信息覆盖；拿不准就空着，不许编。
            - 旧档案如果写成了聊天记录（「对方会问我…」这种），请提炼成事实，不要原样留着。

            严格按照这个格式输出（一行一栏，空的就写「-」）：
            称呼：他对我的称呼 / 我该怎么叫他
            身份：他是谁、多大、做什么
            在做的事：最近在忙什么
            喜欢：具体喜欢的东西或相处方式
            不喜欢：明确讨厌的事
            约定：说好的事、要提醒他的事
            注意：和他聊天时要顺着他的性子注意什么（例如：别催他、他怕吵、他喜欢先说结论）
        """.trimIndent()

        val out = ApiClient.chat(
            baseUrl = p.baseUrl,
            apiKey = p.apiKey,
            model = p.model,
            system = SYSTEM,
            history = emptyList(),
            userText = ask,
            timeoutMs = 45_000
        )
        if (!out.ok) {
            Log2.add("[mem] 接口失败：" + (out.error ?: "未知"))
            return false
        }

        val cleaned = normalize(out.text)
        if (cleaned.isEmpty()) {
            Log2.add("[mem] 输出不合格式：" + out.text.replace("\n", " / ").take(70))
            return false
        }
        // 一条都没变就别浪费一次更新时间戳
        if (cleaned == p.memory) {
            p.memoryAt = System.currentTimeMillis()
            return true
        }
        p.memory = cleaned
        p.memoryAt = System.currentTimeMillis()
        Log2.add("[mem] 档案已更新（${cleaned.length} 字 / ${cleaned.lines().size} 栏）")
        return true
    }

    /**
     * 把模型输出压成「称呼：…」六行。模型偶尔会加标题、编号、markdown，
     * 这里一律只认「栏目名：内容」这种行。
     */
    private fun normalize(raw: String): String {
        // 模型经常把七栏写成一整行（「称呼：阿哲 身份：24 岁 …」），先按栏目名把它们切开
        var text = raw.replace("**", "")
        text = text.replace(Regex("在做的事\\s*[:：]"), "\n在做的事：")
        text = text.replace(Regex("不喜欢\\s*[:：]"), "\n不喜欢：")
        text = text.replace(Regex("(?<!不)喜欢\\s*[:：]"), "\n喜欢：")
        text = text.replace(Regex("称呼\\s*[:：]"), "\n称呼：")
        text = text.replace(Regex("身份\\s*[:：]"), "\n身份：")
        text = text.replace(Regex("约定\\s*[:：]"), "\n约定：")
        text = text.replace(Regex("注意\\s*[:：]"), "\n注意：")

        val picked = LinkedHashMap<String, String>()
        for (lineRaw in text.lines()) {
            val line = lineRaw.trim()
                .removePrefix("- ").removePrefix("* ").removePrefix("· ")
                .replace("**", "")
                .trim()
            if (line.isEmpty()) continue
            val cut = line.indexOfFirst { it == '：' || it == ':' }
            if (cut <= 0) continue
            val key = line.substring(0, cut).trim()
            val value = line.substring(cut + 1).trim().trimEnd('。', '；', ';', '，', ',')
            if (key !in KEYS) continue
            if (value.isEmpty() || value == "-" || value == "—" || value == "无") continue
            if (value.length > 40) continue
            picked[key] = value.take(40)
        }
        if (picked.isEmpty()) return ""
        val sb = StringBuilder()
        for (k in KEYS) {
            val v = picked[k] ?: continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(k).append('：').append(v)
        }
        return sb.toString().take(MAX_CHARS)
    }
}