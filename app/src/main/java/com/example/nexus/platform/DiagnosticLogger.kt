package com.example.nexus.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe diagnostic and crash logger for Nexus Switch subsystems.
 * Retains a bounded ring buffer for live Compose UI inspection and persists logs to app filesDir.
 */
object DiagnosticLogger {

  enum class Level { DEBUG, INFO, WARN, ERROR }

  data class LogEntry(
    val timestampMs: Long,
    val level: Level,
    val subsystem: String,
    val message: String,
  ) {
    fun formatLine(): String {
      val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
      return "${fmt.format(Date(timestampMs))} [${level.name.first()}][$subsystem] $message"
    }
  }

  private const val MAX_BUFFER = 400
  private val buffer = ArrayDeque<LogEntry>(MAX_BUFFER)
  private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
  val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

  @Volatile private var logFile: File? = null

  fun init(logDir: File) {
    if (!logDir.exists()) logDir.mkdirs()
    logFile = File(logDir, "nexus_runtime.log")
    info("SYS", "DiagnosticLogger initialized at ${logFile?.absolutePath}")
  }

  fun debug(subsystem: String, message: String) = log(Level.DEBUG, subsystem, message)
  fun info(subsystem: String, message: String) = log(Level.INFO, subsystem, message)
  fun warn(subsystem: String, message: String) = log(Level.WARN, subsystem, message)
  fun error(subsystem: String, message: String) = log(Level.ERROR, subsystem, message)

  @Synchronized
  fun log(level: Level, subsystem: String, message: String) {
    val entry = LogEntry(System.currentTimeMillis(), level, subsystem, message)
    if (buffer.size >= MAX_BUFFER) {
      buffer.removeFirst()
    }
    buffer.addLast(entry)
    _entries.value = buffer.toList()
    runCatching {
      logFile?.appendText(entry.formatLine() + "\n")
    }
  }

  @Synchronized
  fun clear() {
    buffer.clear()
    _entries.value = emptyList()
    runCatching { logFile?.writeText("") }
  }

  @Synchronized
  fun dumpAsText(): String {
    return buffer.joinToString("\n") { it.formatLine() }
  }
}
