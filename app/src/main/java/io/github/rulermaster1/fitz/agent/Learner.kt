package io.github.rulermaster1.fitz.agent

import io.github.rulermaster1.fitz.core.Graph
import io.github.rulermaster1.fitz.data.AppJson
import io.github.rulermaster1.fitz.data.LearnMode
import io.github.rulermaster1.fitz.data.Memory
import io.github.rulermaster1.fitz.data.MemoryKind
import io.github.rulermaster1.fitz.data.MemoryScope
import io.github.rulermaster1.fitz.data.MemoryStatus
import io.github.rulermaster1.fitz.data.Proposal
import io.github.rulermaster1.fitz.data.ProposalType
import io.github.rulermaster1.fitz.data.now
import io.github.rulermaster1.fitz.device.FitzAccessibilityService
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Learns durable facts from the user's clarifications (DESIGN §5.3): after an ask / ask_user / checkpoint / confirm
 * edit — or a plain-text reply to a question Fitz ended its turn with — a cheap background-model call extracts
 * facts that will matter again ("my wife" = contact "Jane Doe" in Cash App, the preferred account, a size) and
 * saves them at once, surfaced as Learned with Undo, following settings.learning.
 */
object ClarifyLearner {
    private val SKIP_ANSWERS = setOf("yes", "no", "always", "done", "ok", "okay", "cancel", "continue", "stop", "not now", "sure", "y", "n")
    private val SECRETISH = Regex("\\b\\d{12,19}\\b|\\b\\d{4,8}\\b.*\\b(code|otp|pin)\\b|password|passcode|cvv", RegexOption.IGNORE_CASE)

    /** True when [answer] may carry a fact worth extracting. */
    fun worthIt(answer: String?): Boolean {
        val a = answer?.trim() ?: return false
        if (a.isEmpty() || a.lowercase().trim('.', '!') in SKIP_ANSWERS) return false
        return a.length >= 2
    }

    /**
     * Runs in the background. [run] receives the Learned chips (null for a parked prompt answered later: the chip is
     * added to the conversation's latest assistant message instead).
     */
    fun learn(run: Run?, conversationId: String, question: String, answer: String, task: String, pkg: String?) {
        val mode = Graph.settings.value.learning
        if (mode == LearnMode.OFF || !worthIt(answer) || SECRETISH.containsMatchIn(answer)) return
        Graph.scope.launch {
            runCatching { extract(run, conversationId, question, answer, task, pkg, mode) }
        }
    }

    private suspend fun extract(run: Run?, conversationId: String, question: String, answer: String, task: String, pkg: String?, mode: LearnMode) {
        val appLabel = pkg?.let { FitzAccessibilityService.instance?.appLabel(it) ?: it }
        val q = MemoryInjector.expand(MemoryInjector.words("$question $answer $task"))
        val related = Graph.memories.all.filter { it.kind != MemoryKind.TRAIL }
            .map { it to MemoryInjector.score(it, q) }.filter { it.second >= 1.0 }.sortedByDescending { it.second }.take(12).map { it.first }
        val known = if (related.isEmpty()) "(none)" else related.joinToString("\n") { "- id ${it.id}: ${it.text}" + (it.targetLabel?.let { l -> " [app: $l]" } ?: "") }
        val sys = "You extract durable personal facts from a phone agent's clarification exchange. Reply with JSON only."
        val prompt = """
The phone agent was doing a task and asked the user a question. Extract facts that will help with FUTURE tasks, so the agent never has to ask again.
Good facts: who a relationship refers to (wife/husband/partner/mom/boss → the exact contact name, number or handle as shown, per app if app-specific), preferred accounts/cards (by nickname, never full numbers), addresses, sizes, default choices the user keeps making, preferred apps.
Not facts: one-off choices for this task only (this time's amount, this message text), yes/no approvals, anything secret (passwords, codes, full card/account numbers).
Task: ${task.take(300)}
Current app: ${appLabel ?: "unknown"}${pkg?.let { " ($it)" } ?: ""}
Agent asked: ${question.take(500)}
User answered: ${answer.take(500)}
Already remembered:
$known

Return {"facts":[{"text":"one plain sentence, e.g. 'The user's wife is the contact \"Jane Doe\" in Cash App (${'$'}jane-d)'","kind":"FACT|PREFERENCE","app_specific":true|false,"keywords":["wife","spouse","jane"],"direct":true|false,"replaces":"memory id it updates, or null"}]}
direct = the user stated it in the answer (not inferred). Include relationship synonyms in keywords. Skip anything already remembered unchanged. Return {"facts":[]} when there is nothing durable.
""".trimIndent()
        val raw = Graph.llm.quick(prompt, sys, background = true, maxTokens = 600, json = true)
        val obj = runCatching { AppJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val facts = obj.objList("facts").take(3)
        for (f in facts) save(run, conversationId, f, pkg, appLabel, mode)
    }

    private fun save(run: Run?, conversationId: String, f: JsonObject, pkg: String?, appLabel: String?, mode: LearnMode) {
        val text = f.str("text")?.trim()?.take(300) ?: return
        if (SECRETISH.containsMatchIn(text)) return
        val kind = if (f.str("kind")?.uppercase() == "PREFERENCE") MemoryKind.PREFERENCE else MemoryKind.FACT
        val appSpecific = f.bool("app_specific") == true && pkg != null && !pkg.contains("launcher", true)
        val scope = if (appSpecific) MemoryScope.APP else MemoryScope.GLOBAL
        val target = if (appSpecific) pkg else null
        val keywords = (f.strList("keywords").map { it.lowercase().trim() } + listOfNotNull(appLabel?.lowercase()?.takeIf { appSpecific }))
            .filter { it.isNotBlank() }.distinct().take(10)
        val direct = f.bool("direct") != false
        val activeNow = when (mode) {
            LearnMode.OFF -> return
            LearnMode.AUTO_FACTS -> true
            LearnMode.SUGGEST -> direct
        }
        // Dedupe: same text, or a near-identical memory.
        val words = MemoryInjector.words(text)
        val dupe = Graph.memories.all.firstOrNull { m ->
            m.text.equals(text, true) || (m.kind != MemoryKind.TRAIL && similarity(words, MemoryInjector.words(m.text)) >= 0.75)
        }
        if (dupe != null) return
        val replaces = f.str("replaces")?.takeIf { it != "null" }?.let { Graph.memories.get(it) }?.takeIf { it.kind != MemoryKind.RULE && it.kind != MemoryKind.TRAIL }
        if (replaces != null && activeNow) {
            Graph.memories.upsert(replaces.copy(text = text, keywords = (replaces.keywords + keywords).distinct().take(12), updatedAt = now(), status = MemoryStatus.ACTIVE, scope = scope, target = target, targetLabel = if (appSpecific) appLabel else null))
            surface(run, conversationId, replaces.id)
            return
        }
        val m = Memory(
            text = text, kind = kind, scope = scope, target = target, targetLabel = if (appSpecific) appLabel else null,
            keywords = keywords, status = if (activeNow) MemoryStatus.ACTIVE else MemoryStatus.SUGGESTED,
            fromAi = !direct, sourceConversationId = conversationId,
        )
        Graph.memories.add(m)
        if (activeNow) {
            surface(run, conversationId, m.id)
        } else {
            val p = Proposal(
                type = ProposalType.MEMORY, title = "Remember this?",
                payloadJson = buildJsonObject { put("memoryId", m.id); put("text", text) }.toString(),
            )
            if (run != null) Graph.engine.addProposal(run, p) else Graph.memories.remove(m.id)
        }
    }

    private fun surface(run: Run?, conversationId: String, id: String) {
        if (run != null) Graph.engine.learnedLate(run, id) else Graph.engine.learnedInConversation(conversationId, null, id)
    }

    private fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return a.intersect(b).size.toDouble() / a.union(b).size
    }
}
