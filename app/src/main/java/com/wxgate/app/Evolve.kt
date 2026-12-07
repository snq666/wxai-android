package com.wxgate.app

/**
 * 关系与情绪的自己长。
 *
 * 和「记忆」不一样：记忆记的是事实（他是谁、在忙什么），
 * 这里记的是**状态**——两个人现在多近、她这会儿什么心情。
 *
 * 原则：
 * 1. 不是单调的。被晾着会退，被认真回应会进，被怼了会不高兴。
 * 2. 一次只挪一点点（温度 ±8 以内），免得聊天里一句话就翻脸/结婚。
 * 3. 心情会自己衰减：过了大半天，再大的情绪也会淡回「平静」。
 */
object Evolve {

    /** 至少间隔这么久才重新算一次，免得每句话都多一次请求 */
    const val MIN_GAP_MS = 8 * 60_000L

    /** 心情半衰：超过这段没有新情绪，就往「平静」掉一级 */
    const val MOOD_DECAY_MS = 45 * 60_000L

    private val MOODS = listOf("平静", "开心", "黏人", "委屈", "生气", "困", "失落", "得意", "紧张", "心软")

    fun stageOf(warmth: Int): String = when {
        warmth < 12 -> "还很生"
        warmth < 30 -> "客气"
        warmth < 50 -> "熟了"
        warmth < 70 -> "亲近"
        warmth < 88 -> "很亲"
        else -> "离不开"
    }

    fun stage(p: Prefs): String =
        p.stage.ifEmpty { stageOf(p.warmth) }

    /**
     * 读当前心情时顺手做时间衰减（只读，不写盘，靠调用方偶尔落盘）。
     * 返回 (心情, 强度)。
     */
    fun moodNow(p: Prefs): Pair<String, Int> {
        val level = p.moodLevel
        val at = p.moodAt
        if (at <= 0L) return p.mood to level
        val idle = System.currentTimeMillis() - at
        if (idle < MOOD_DECAY_MS) return p.mood to level
        val drops = (idle / MOOD_DECAY_MS).toInt().coerceAtMost(4)
        val next = (level - drops).coerceAtLeast(1)
        return if (next <= 1) "平静" to 1 else p.mood to next
    }

    /** 把人话塞进 system prompt：让她知道「我们现在是什么关系、我什么心情」。 */
    fun hint(p: Prefs): String {
        val (mood, level) = moodNow(p)
        val sb = StringBuilder()
        sb.append("你和他现在的关系：").append(stage(p))
            .append("（亲密度 ").append(p.warmth).append("/100）。")
        sb.append("亲密度是会变的：他要是敷衍、很久不理你，你会往后退；")
        sb.append("他要是认真听你说、记得你讲过的事，你会更靠近。别装作永远一样热。")
        if (level > 1 || mood != "平静") {
            sb.append("\n你现在的心情：").append(mood).append("（").append(level).append("/5）。")
            sb.append("心情会渗进语气里——不用报菜名说自己什么情绪，但别用相反的口气说话。")
        }
        return sb.toString()
    }

    /**
     * 拿最近几轮对话，更新关系与心情。返回 true 表示真的改了。
     * 走一次小请求，模型只回五行，解析失败就什么都不改（宁可不动）。
     */
    fun refresh(p: Prefs, transcript: List<ApiClient.Msg>, force: Boolean = false): Boolean {
        if (transcript.size < 4) return false
        val now = System.currentTimeMillis()
        if (!force && now - p.evolveAt < MIN_GAP_MS) return false

        val (mood, level) = moodNow(p)
        val system = "你只做状态整理，不聊天，不解释。按行输出，一共五行，不要别的内容。"
        val prompt = buildString {
            append("现在的关系：").append(stage(p)).append("，亲密度 ").append(p.warmth).append("/100\n")
            append("现在的心情：").append(mood).append("，强度 ").append(level).append("/5\n\n")
            append("最近的对话：\n")
            transcript.takeLast(8).forEach {
                append(if (it.role == "assistant") "她：" else "他：").append(it.content.take(80)).append('\n')
            }
            append(
                "\n根据这段对话，判断关系该往哪挪、她现在是什么心情。只输出这五行：\n" +
                    "关系：<六个字以内的说法，比如 还很生/客气/熟了/亲近/很亲>\n" +
                    "温度：<一个 -8 到 +8 的整数，表示亲密度变化；他敷衍或冷淡就给负数>\n" +
                    "心情：<从这些里挑一个：" + MOODS.joinToString("、") + ">\n" +
                    "强度：<1 到 5 的整数>\n" +
                    "语气：<十个字以内，她下一句会是什么口气，比如 有点赌气/软下来/平常>\n" +
                    "注意：他如果只是普通寒暄，温度给 0、心情给 平静，不要强行加戏。"
            )
        }

        val out = ApiClient.chat(
            baseUrl = p.baseUrl,
            apiKey = p.apiKey,
            model = p.model,
            system = system,
            history = emptyList(),
            userText = prompt,
            timeoutMs = 40_000
        )
        if (out.error != null) {
            Log2.add("[ev] 失败：" + out.error)
            return false
        }
        val text = out.text

        val delta = Regex("温度\\s*[:：]\\s*([+-]?\\d{1,2})").find(text)?.groupValues?.get(1)
            ?.toIntOrNull()?.coerceIn(-8, 8) ?: 0
        val newStage = Regex("关系\\s*[:：]\\s*(\\S{1,8})").find(text)?.groupValues?.get(1)?.trim() ?: ""
        val newMood = Regex("心情\\s*[:：]\\s*(\\S{1,6})").find(text)?.groupValues?.get(1)?.trim() ?: ""
        val newLevel = Regex("强度\\s*[:：]\\s*(\\d)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val tone = Regex("语气\\s*[:：]\\s*(.{1,14})").find(text)?.groupValues?.get(1)?.trim() ?: ""

        if (delta == 0 && newStage.isEmpty() && newMood.isEmpty()) {
            Log2.add("[ev] 这次没变化")
            p.evolveAt = now
            return false
        }

        val before = p.warmth
        if (delta != 0) p.warmth = (p.warmth + delta).coerceIn(0, 100)
        if (newStage.isNotEmpty()) p.stage = newStage
        if (newMood.isNotEmpty() && MOODS.contains(newMood)) {
            p.mood = newMood
            p.moodLevel = if (newLevel in 1..5) newLevel else 3
            p.moodAt = now
        }
        if (tone.isNotEmpty()) p.lastTone = tone
        p.evolveAt = now

        val arrow = when {
            p.warmth > before -> "近了一点"
            p.warmth < before -> "退了一点"
            else -> "没动"
        }
        Log2.add("[ev] ${stage(p)}（温度 ${p.warmth}，$arrow）· ${p.mood} $level/5")
        return true
    }
}