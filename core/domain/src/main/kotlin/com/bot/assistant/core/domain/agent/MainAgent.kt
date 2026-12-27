package com.bot.assistant.core.domain.agent

enum class AgentKind { PHONE, SCREEN, ANSWER }

data class SubTask(val agent: AgentKind, val goal: String)

data class MainAgentReport(val results: List<Pair<SubTask, StepResult>>, val summary: String)

/**
 * The only agent the user talks to. It splits a request into sub-tasks, hands each
 * one to a sub-agent, and steps in to re-plan once when a sub-agent fails.
 */
class MainAgent(
    private val llm: LlmCompleter,
    private val agents: Map<AgentKind, SubAgent>,
    private val onProgress: (String) -> Unit = {}
) {
    suspend fun handle(request: String): MainAgentReport {
        val tasks = plan(request)
        val results = mutableListOf<Pair<SubTask, StepResult>>()
        for ((index, task) in tasks.withIndex()) {
            onProgress("${index + 1}/${tasks.size} ${task.agent}: ${task.goal}")
            var result = dispatch(task, request)
            var used = task
            if (result.status == StepStatus.NOT_HANDLED) {
                used = task.copy(agent = AgentKind.SCREEN)
                result = dispatch(used, request)
            }
            if (result.status == StepStatus.FAILED) {
                val hint = llm.complete(
                    "A phone automation step failed. Rewrite the goal as a clearer, different approach. Reply with one line only.",
                    "Goal: ${used.goal}\nError: ${result.message}",
                    80
                )?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
                if (hint != null) {
                    onProgress("Main agent retry: $hint")
                    used = used.copy(goal = "${used.goal}. Try this: $hint")
                    result = dispatch(used, request)
                }
            }
            results += used to result
            if (result.status != StepStatus.DONE) break
        }
        return MainAgentReport(results, summarize(tasks.size, results))
    }

    private suspend fun dispatch(task: SubTask, request: String): StepResult =
        agents[task.agent]?.run(task.goal, request)
            ?: StepResult(StepStatus.FAILED, "${task.agent} agent available nahi hai.")

    suspend fun plan(request: String): List<SubTask> {
        val reply = llm.complete(PLANNER, "Request: ${request.take(500)}\nSteps:", 160)
        return parsePlan(reply.orEmpty()).ifEmpty { fallbackPlan(request) }
    }

    private fun summarize(total: Int, results: List<Pair<SubTask, StepResult>>): String {
        val last = results.lastOrNull()?.second ?: return "Koi step nahi bana."
        return when {
            results.size == total && last.status == StepStatus.DONE ->
                if (total == 1) last.message else "Saare $total kaam ho gaye. ${last.message}"
            last.status == StepStatus.NEEDS_APPROVAL ->
                "${last.message} Approve kijiye." + if (results.size < total) " Baaki kaam uske baad dobara boliye." else ""
            else -> "Step ${results.size}/$total par ruka: ${last.message}"
        }
    }

    companion object {
        const val MAX_TASKS = 5
        private val LINE = Regex("^\\W*(?:\\d+[.)]\\s*)?(PHONE|SCREEN|ANSWER)\\s*[:\\-]\\s*(.+)$", RegexOption.IGNORE_CASE)
        private val SPLITTER = Regex("\\s+(?:and then|then|and|aur phir|aur fir|uske baad|ke baad|phir|fir|aur)\\s+", RegexOption.IGNORE_CASE)

        val PLANNER = """
            Split the request into at most 5 ordered steps, one per line, as AGENT: goal
            PHONE = torch, volume, media, timer, alarm, reminder, note, battery, time, open app, settings page, web search, call, SMS
            SCREEN = tap, type, read or scroll inside an app
            ANSWER = answer a question or write text
            Keep names and message text exactly. Output only the step lines.
        """.trimIndent()

        fun parsePlan(raw: String): List<SubTask> =
            raw.lineSequence().mapNotNull { line ->
                LINE.find(line.trim())?.let {
                    SubTask(AgentKind.valueOf(it.groupValues[1].uppercase()), it.groupValues[2].trim())
                }
            }.take(MAX_TASKS).toList()

        fun fallbackPlan(request: String): List<SubTask> =
            request.split(SPLITTER).map { it.trim() }.filter { it.isNotEmpty() }
                .take(MAX_TASKS).map { SubTask(AgentKind.PHONE, it) }
    }
}

/** Decides whether an utterance goes to the agents or to the normal fast path. */
object AgentTrigger {
    private val PREFIX = Regex("^(agent|jarvis agent)[,:]?\\s+", RegexOption.IGNORE_CASE)
    private val COMPOUND = Regex("\\s(and then|then|and|aur|phir|fir|uske baad|ke baad|karke)\\s")
    private val ACTION = Regex(
        "\\b(open|kholo|khol|send|bhejo|bhej|search|type|likho|likh|click|tap|dabao|scroll|play|chalao|" +
            "call|message|reply|post|read|padho|set|lagao|turn|on karo|off karo|band karo|jalao)\\b"
    )
    private val IN_APP = Regex("\\s(pe|par|mein|me|on|in)\\s")
    private val SCREEN_WORDS = Regex("\\b(screen|click|tap|scroll|dabao)\\b")
    private val QUESTION = Regex("^(how|what|why|who|when|kaise|kya|kyu|kyun)\\b|\\bkaise\\b")

    private val FREE_TEXT = Regex("^(note|save note|add note|write note|remind me|reminder)\\b")
    private val STOP_WORDS = setOf("stop", "ruko", "ruk jao", "band karo", "cancel", "stop jarvis", "रुको")

    fun strip(text: String): String = text.trim().replace(PREFIX, "")

    fun isStopCommand(text: String): Boolean {
        val cleaned = text.trim().lowercase()
            .trim('.', '!', '?', ',', ';', ':', '।', '"', '\'')
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned in STOP_WORDS
    }

    fun shouldDelegate(text: String, fastPathHandled: Boolean): Boolean {
        val t = text.trim().lowercase()
        if (PREFIX.containsMatchIn(t)) return true
        if (QUESTION.containsMatchIn(t) || FREE_TEXT.containsMatchIn(t)) return false
        val acts = ACTION.containsMatchIn(t)
        if (acts && COMPOUND.containsMatchIn(t)) return true
        if (fastPathHandled) return false
        return SCREEN_WORDS.containsMatchIn(t) || (acts && IN_APP.containsMatchIn(t))
    }
}
