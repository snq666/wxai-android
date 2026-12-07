package com.wxgate.app

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PersonaFragment : Fragment(R.layout.fragment_persona) {

    private lateinit var p: Prefs
    private lateinit var etName: EditText
    private lateinit var etRelation: EditText
    private lateinit var etIdentity: EditText
    private lateinit var etAddress: EditText
    private lateinit var etTone: EditText
    private lateinit var etStyle: EditText
    private lateinit var etCatch: EditText
    private lateinit var etTaboo: EditText
    private lateinit var etMemory: EditText
    private lateinit var tvMemoryAt: TextView
    private lateinit var tvEvolve: TextView
    private lateinit var chipsLength: ChipGroup
    private lateinit var chipsEmoji: ChipGroup

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        p = Prefs.of(requireContext())

        etName = view.findViewById(R.id.et_name)
        etRelation = view.findViewById(R.id.et_relation)
        etIdentity = view.findViewById(R.id.et_identity)
        etAddress = view.findViewById(R.id.et_address)
        etTone = view.findViewById(R.id.et_tone)
        etStyle = view.findViewById(R.id.et_style)
        etCatch = view.findViewById(R.id.et_catch)
        etTaboo = view.findViewById(R.id.et_taboo)
        etMemory = view.findViewById(R.id.et_memory)
        tvMemoryAt = view.findViewById(R.id.tv_memory_at)
        tvEvolve = view.findViewById(R.id.tv_evolve_state)

        chipsLength = view.findViewById(R.id.chips_length)
        chipsEmoji = view.findViewById(R.id.chips_emoji)
        val swMemory = view.findViewById<MaterialSwitch>(R.id.sw_memory)
        val btnClear = view.findViewById<TextView>(R.id.btn_memory_clear)
        val btnNow = view.findViewById<TextView>(R.id.btn_memory_now)
        val btnPreview = view.findViewById<View>(R.id.btn_preview)

        etName.setText(p.name)
        etRelation.setText(p.relation)
        etIdentity.setText(p.identity)
        etAddress.setText(p.address)
        etTone.setText(p.tone)
        etStyle.setText(p.style)
        etCatch.setText(p.catchphrase)
        etTaboo.setText(p.taboo)
        etMemory.setText(p.memory)
        swMemory.isChecked = p.memoryAuto
        renderMemoryAt()

        val swEvolve = view.findViewById<MaterialSwitch>(R.id.sw_evolve)
        swEvolve.isChecked = p.evolveOn
        swEvolve.onChanged { p.evolveOn = it; renderEvolve() }
        renderEvolve()

        etName.onChanged { p.name = it }
        etRelation.onChanged { p.relation = it }
        etIdentity.onChanged { p.identity = it }
        etAddress.onChanged { p.address = it }
        etTone.onChanged { p.tone = it }
        etStyle.onChanged { p.style = it }
        etCatch.onChanged { p.catchphrase = it }
        etTaboo.onChanged { p.taboo = it }
        etMemory.onChanged { val v = it.trim(); if (v != p.memory) p.memory = v }

        // 只剩长度、表情这两个机械参数还用选；性格、关系全部手填
        chipsLength.bindChoice(LENGTH_IDS, p.lengthIndex.coerceIn(0, 2)) { p.lengthIndex = it }
        chipsEmoji.bindChoice(EMOJI_IDS, p.emojiLevel.coerceIn(0, 2)) { p.emojiLevel = it }

        // 记忆
        swMemory.onChanged { on ->
            p.memoryAuto = on
            renderMemoryAt()
        }

        btnClear.setOnClickListener {
            p.memory = ""
            p.memoryAt = 0L
            // 连「最近一轮对话」也一起清掉，否则下一次整理又会把刚才清掉的东西重新写回来
            p.transcript = ""
            RunnerService.lastHistory = emptyList()
            etMemory.setText("")
            renderMemoryAt()
            Log2.add("[mem] 已清空档案")
        }

        btnNow.setOnClickListener {
            val history = if (RunnerService.lastHistory.isNotEmpty()) {
                RunnerService.lastHistory
            } else {
                p.transcript.lines().filter { it.length > 2 }.map { line ->
                    val role = if (line.startsWith("a|")) "assistant" else "user"
                    ApiClient.Msg(role, line.substring(2))
                }
            }
            if (history.isEmpty()) {
                toast("还没有聊天记录可整理")
                return@setOnClickListener
            }
            Log2.add("[mem] 手动整理，${history.size} 条记录")
            toast("正在整理…")
            Thread {
                val ok = Memory.refreshNow(p, history)
                activity?.runOnUiThread {
                    etMemory.setText(p.memory)
                    renderMemoryAt()
                    toast(if (ok) "已重新整理" else "整理失败，检查一下接口")
                }
            }.start()
        }

        btnPreview.setOnClickListener { preview() }
    }

    /** 拿当前设置试生成一句话，让用户立刻看到效果 */
    private fun preview() {
        val ctx = requireContext()
        val prefs = Prefs.of(ctx)
        val system = Persona.system(prefs)
        val dlg = MaterialAlertDialogBuilder(ctx)
            .setTitle("她会这样回你")
            .setMessage("正在想…")
            .setPositiveButton("知道了", null)
            .setNeutralButton("再来一句") { _, _ -> preview() }
            .create()
        dlg.show()

        Thread {
            val out = ApiClient.chat(
                baseUrl = prefs.baseUrl,
                apiKey = prefs.apiKey,
                model = prefs.model,
                system = system,
                history = emptyList(),
                userText = "在干嘛呢",
                timeoutMs = 30_000
            )
            ctx.mainExecutor.execute {
                if (!dlg.isShowing) return@execute
                dlg.setMessage(
                    if (out.ok) out.text
                    else "生成失败：" + (out.error ?: "检查一下接口设置")
                )
            }
        }.start()
    }

    private fun renderMemoryAt() {
        tvMemoryAt.text = when {
            p.memory.isBlank() -> if (p.memoryAuto) "还没开始记，聊几句就会自己攒" else "已关闭"
            p.memoryAt <= 0L -> "手动填写的"
            else -> "更新于 " + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(p.memoryAt))
        }
    }

    private fun renderEvolve() {
        val (mood, level) = Evolve.moodNow(p)
        tvEvolve.text = if (!p.evolveOn) {
            "关系：不会自己变（手动写死）"
        } else {
            "关系：${Evolve.stage(p)} · 温度 ${p.warmth}/100 · 心情 $mood $level/5"
        }
    }

    override fun onResume() {
        super.onResume()
        if (::tvEvolve.isInitialized) renderEvolve()
    }

    private fun toast(s: String) {
        Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val LENGTH_IDS = listOf(R.id.chip_len_0, R.id.chip_len_1, R.id.chip_len_2)
        private val EMOJI_IDS = listOf(R.id.chip_emoji_0, R.id.chip_emoji_1, R.id.chip_emoji_2)
    }
}