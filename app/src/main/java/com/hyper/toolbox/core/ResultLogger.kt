package com.hyper.toolbox.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogEntry(
    val time: String,
    val capabilityId: String,
    val title: String,
    val args: Map<String, String>,
    val backend: Backend?,
    val ok: Boolean,
    val output: String
)

object ResultLogger {
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun log(cap: Capability, args: Map<String, String>, r: ExecResult) {
        val entry = LogEntry(
            time = fmt.format(Date()),
            capabilityId = cap.id,
            title = cap.title,
            args = args,
            backend = r.backend,
            ok = r.ok,
            output = r.output.take(8000)
        )
        _logs.value = (listOf(entry) + _logs.value).take(300)
    }

    fun clear() { _logs.value = emptyList() }
}
