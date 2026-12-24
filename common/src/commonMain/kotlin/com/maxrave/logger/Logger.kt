/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.logger

import co.touchlab.kermit.Logger
import co.touchlab.kermit.Message
import co.touchlab.kermit.MessageStringFormatter
import co.touchlab.kermit.Severity
import co.touchlab.kermit.Tag
import co.touchlab.kermit.io.RollingFileLogWriter
import co.touchlab.kermit.io.RollingFileLogWriterConfig
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

object Logger {
    private val logger = Logger

    // Tags suppressed at all log levels. Add a tag here to silence its logs globally.
    private val mutedTags =
        setOf(
            "DiscordWebSocket",
        )

    private fun isMuted(tag: String): Boolean = tag in mutedTags

    const val APP_LOG = "app"
    const val ERROR_LOG = "error"

    // At most 6 MB of app log and 1 MB of errors: a day or more of Info lines, and as much as an
    // export reads.
    private const val APP_LOG_FILES = 4
    private const val APP_LOG_BYTES = 1_500_000L
    private const val ERROR_LOG_FILES = 2
    private const val ERROR_LOG_BYTES = 500_000L

    /** The folder [enableFileLogging] writes to; null while the log only reaches Logcat/console. */
    var logDirectory: String? = null
        private set

    /**
     * Mirrors the log onto disk under [directory]: Info and above into [APP_LOG], Error alone into
     * [ERROR_LOG]. Debug stays on Logcat/console only. Called once at startup by each app.
     *
     * Kermit's RollingFileLogWriter writes on a thread of its own, so a caller never waits on the
     * disk, and rolls each file over by size, so the folder never grows past the sizes above.
     */
    fun enableFileLogging(directory: String) {
        if (logDirectory != null) return
        val path = Path(directory)
        // The writer opens its file but never creates the folder, and a missing one only drops lines.
        runCatching { SystemFileSystem.createDirectories(path) }
        logDirectory = directory
        deleteFilesPastLimit()
        logger.addLogWriter(
            LevelFileWriter(path, APP_LOG, rollOnSize = APP_LOG_BYTES, maxLogFiles = APP_LOG_FILES, minSeverity = Severity.Info),
            LevelFileWriter(path, ERROR_LOG, rollOnSize = ERROR_LOG_BYTES, maxLogFiles = ERROR_LOG_FILES, minSeverity = Severity.Error),
        )
    }

    /** Files an earlier build kept (it had 12 of 5 MB); the writer only ever touches its own numbers. */
    private fun deleteFilesPastLimit() {
        val directory = logDirectory ?: return
        for ((name, count) in listOf(APP_LOG to APP_LOG_FILES, ERROR_LOG to ERROR_LOG_FILES)) {
            for (index in count until 20) {
                runCatching { SystemFileSystem.delete(Path(directory, "$name-$index.log"), mustExist = false) }
            }
        }
    }

    /**
     * Empties the log for good: every `.log` file in the folder, the crash and audio ones beside
     * [APP_LOG] and [ERROR_LOG] included. The two live files are emptied rather than deleted, since
     * their writers hold them open and append; what comes next starts at the top again.
     */
    fun clearFiles() {
        val directory = logDirectory ?: return
        val live = setOf("$APP_LOG.log", "$ERROR_LOG.log")
        runCatching { SystemFileSystem.list(Path(directory)) }
            .getOrDefault(emptyList())
            .filter { it.name.endsWith(".log") }
            .forEach { file ->
                runCatching {
                    if (file.name in live) {
                        SystemFileSystem.sink(file, append = false).close()
                    } else {
                        SystemFileSystem.delete(file, mustExist = false)
                    }
                }
            }
    }

    /**
     * The files behind [name] ([APP_LOG] or [ERROR_LOG]), oldest first, whether they exist yet or
     * not; empty before [enableFileLogging]. RollingFileLogWriter's own naming: `<name>.log` is the
     * live file, `<name>-N.log` the older ones.
     */
    fun logFiles(name: String): List<String> {
        val directory = logDirectory ?: return emptyList()
        val count = if (name == ERROR_LOG) ERROR_LOG_FILES else APP_LOG_FILES
        return (count - 1 downTo 0).map { index ->
            Path(directory, if (index == 0) "$name.log" else "$name-$index.log").toString()
        }
    }

    fun d(
        tag: String,
        message: String,
    ) {
        if (isMuted(tag)) return
        logger.d(
            tag = tag,
            message = {
                message
            },
        )
    }

    fun i(
        tag: String,
        message: String,
    ) {
        if (isMuted(tag)) return
        logger.i(tag = tag, message = { message })
    }

    fun w(
        tag: String,
        message: String,
    ) {
        if (isMuted(tag)) return
        logger.w(tag = tag, message = { message })
    }

    fun e(
        tag: String,
        message: String,
        e: Throwable? = null,
    ) {
        if (isMuted(tag)) return
        logger.e(throwable = e, tag = tag, message = { message })
    }
}

/** A rolling log file that takes [minSeverity] and above only. */
private class LevelFileWriter(
    directory: Path,
    name: String,
    rollOnSize: Long,
    maxLogFiles: Int,
    private val minSeverity: Severity,
) : RollingFileLogWriter(
    config =
        RollingFileLogWriterConfig(
            logFileName = name,
            logFilePath = directory,
            rollOnSize = rollOnSize,
            maxLogFiles = maxLogFiles,
        ),
    messageStringFormatter = LogLineFormatter,
) {
    override fun isLoggable(
        tag: String,
        severity: Severity,
    ): Boolean = severity >= minSeverity
}

/**
 * One entry per line, logcat-style: `I/Tag: message`. The writer puts the timestamp in front and a
 * throwable's stack trace on the lines after, which is the shape the App log screen parses.
 */
private object LogLineFormatter : MessageStringFormatter {
    override fun formatMessage(
        severity: Severity?,
        tag: Tag?,
        message: Message,
    ): String = "${severity?.name?.first() ?: '-'}/${tag?.tag.orEmpty()}: ${message.message}"
}

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}