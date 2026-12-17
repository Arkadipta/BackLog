package com.backlog.synctest

import com.backlog.repo.TaskDraft
import com.backlog.sync.SyncSecret
import com.backlog.sync.SyncStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.io.File
import java.nio.file.Files
import kotlin.system.exitProcess

/**
 * The secret the scenarios pair with: bytes 00…1f, as in `SyncSecretTest`.
 * Its auth token, which run.sh gives the throwaway Worker, is
 * `eQoLPrIsQJMBgbR9FJNa5LGVZcW4cslnwNB-1CJLNiA`. Test use only.
 */
const val TEST_SECRET = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

/**
 * The purge age the scenarios expect of the Worker (6.1): run.sh starts it
 * with `PURGE_AFTER_MS` set to this, so tombstones a few seconds old can be
 * purged. Change both together.
 */
const val SCENARIO_PURGE_AFTER_MS = 3_000L

private const val USAGE = """
Usage:
  synctest scenarios [--url URL] [--secret SECRET] [--only NAME,…] [--keep]
      Plays the scripted scenarios against the Worker at URL (default
      http://127.0.0.1:8787), each with new simulated devices. Exits 1 if
      any device ends a scenario with a different dump. synctest/run.sh starts
      a throwaway Worker and runs this. The purge scenarios (6.1) need a
      DEV_MODE Worker with PURGE_AFTER_MS=3000, as run.sh starts it.
  synctest list
      Names the scenarios.
  synctest device --db FILE [--url URL | --folder DIR] [--secret SECRET]
                  [--name NAME] [--clock-offset-days N] COMMAND
      One device, kept in FILE between runs, for checking another client
      (3.5). With --folder it syncs through DIR as a device on Syncthing
      does (6.3): DIR is the shared folder, holding backlog-sync. Use one
      of --url and --folder with a FILE, never both. --clock-offset-days moves the device's clock N days (negative
      for the past); the offset learned from the Worker is kept in FILE,
      so pass the same N on every run with FILE. A new FILE with N = -91
      stamps what it does before its first sync 91 days back, which makes
      a tombstone old enough to purge (6.1b). COMMAND is one of:
        sync          one sync cycle; prints the report
        purge         puts this device's tombstones older than 90 days
                      forward and drops those the Worker purged (6.1);
                      prints the rows dropped
        devices       prints the devices the Worker waits for (D27)
        add TITLE     adds a task to the Inbox
        delete ID     deletes a task
        tasks         prints the live tasks
        dump          prints every row with values and stamps
        calendar FROM TO
                      prints each day's tasks as the calendars show them
                      (5.2): dates as YYYY-MM-DD, ~ for a future repeat
                      (D26), [x] for a completed task
        reschedule ID DATE [TIME]
                      moves a task as a calendar drag does: to DATE
                      (YYYY-MM-DD), keeping its time unless TIME (HH:MM)

SECRET is the master secret, base64url (default: the scenarios' test secret).
"""

fun main(args: Array<String>) {
    val code = try {
        runBlocking { run(args.toList()) }
    } catch (e: UsageError) {
        System.err.println(e.message)
        System.err.println(USAGE.trimIndent())
        2
    }
    // OkHttp's idle threads would keep the JVM alive for a minute.
    exitProcess(code)
}

private class UsageError(message: String) : Exception(message)

private class Options(args: List<String>) {
    val flags = mutableMapOf<String, String>()
    val switches = mutableSetOf<String>()
    val positional = mutableListOf<String>()

    init {
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "--keep" -> switches += a
                a.startsWith("--") -> flags[a] = args.getOrNull(++i) ?: throw UsageError("$a needs a value")
                else -> positional += a
            }
            i++
        }
    }

    val url get() = flags["--url"] ?: "http://127.0.0.1:8787"

    val secret: SyncSecret get() = try {
        SyncSecret.parse(flags["--secret"] ?: TEST_SECRET)
    } catch (e: IllegalArgumentException) {
        throw UsageError("--secret: ${e.message}")
    }
}

private suspend fun run(args: List<String>): Int {
    val command = args.firstOrNull() ?: "scenarios"
    val options = Options(args.drop(1))
    return when (command) {
        "scenarios" -> runScenarios(options)
        "list" -> {
            for (s in scenarios) println("${s.name.padEnd(28)} ${s.summary}")
            0
        }
        "device" -> runDevice(options)
        "-h", "--help", "help" -> throw UsageError("")
        else -> throw UsageError("unknown command '$command'")
    }
}

private suspend fun runScenarios(options: Options): Int {
    val only = options.flags["--only"]?.split(',')?.map { it.trim() }?.toSet()
    val unknown = only.orEmpty() - scenarios.map { it.name }.toSet()
    if (unknown.isNotEmpty()) throw UsageError("unknown scenario: ${unknown.joinToString()}")
    val chosen = scenarios.filter { only == null || it.name in only }
    val dir = Files.createTempDirectory("backlog-synctest").toFile()
    val env = Env(options.url, options.secret, dir, SCENARIO_PURGE_AFTER_MS)

    println("BackLog sync scenarios (3.4) against ${options.url}")
    var failed = 0
    for (scenario in chosen) {
        val scope = ScenarioScope(scenario.name, env)
        val started = System.nanoTime()
        val error = try {
            scenario.body(scope)
            // The rule for every scenario: all its devices end with the same dump.
            scope.converge()
            null
        } catch (e: ScenarioFailure) {
            e.message
        } catch (e: Exception) {
            e.stackTraceToString()
        } finally {
            scope.closeAll()
        }
        val seconds = "%.1f s".format((System.nanoTime() - started) / 1e9)
        val mark = if (error == null) "ok  " else "FAIL"
        println("  $mark ${scenario.name.padEnd(28)} ${seconds.padStart(7)}  ${scope.devices.size} devices")
        println("       ${scenario.summary}")
        for (line in scope.notes) println("       · $line")
        if (error != null) {
            failed++
            println(error.prependIndent("       "))
        }
    }
    if (options.switches.contains("--keep")) println("Databases kept in $dir") else dir.deleteRecursively()
    println(if (failed == 0) "All ${chosen.size} scenarios converged." else "$failed of ${chosen.size} scenarios failed.")
    return if (failed == 0) 0 else 1
}

private suspend fun runDevice(options: Options): Int {
    val db = options.flags["--db"] ?: throw UsageError("device needs --db FILE")
    val action = options.positional.firstOrNull() ?: throw UsageError("device needs a command")
    File(db).absoluteFile.parentFile.mkdirs()
    val offsetDays = options.flags["--clock-offset-days"]?.let {
        it.toLongOrNull() ?: throw UsageError("--clock-offset-days needs a whole number")
    } ?: 0
    val device = SimDevice.open(
        options.flags["--name"] ?: "synctest", File(db), options.url, options.secret,
        clockOffsetMillis = offsetDays * 24 * 60 * 60 * 1000,
        folder = options.flags["--folder"]?.let { File(it).absoluteFile.also { dir -> if (!dir.isDirectory) throw UsageError("--folder: $dir isn’t a folder") } },
    )
    try {
        when (action) {
            "sync" -> {
                val r = device.sync()
                println(r)
                if (r.status !is SyncStatus.Idle) return 1
            }
            "purge" -> println("${device.purge()} rows purged")
            "devices" -> for (d in device.syncedDevices()) {
                val seen = java.time.Instant.ofEpochMilli(d.lastSeenAt)
                println("${d.id}  ${d.name ?: "(no name)"}  last pull ${d.lastPullSeq ?: "-"}  seen $seen${if (d.isThisDevice) "  (this device)" else ""}")
            }
            "add" -> {
                val title = options.positional.drop(1).joinToString(" ").ifBlank { throw UsageError("add needs a title") }
                val inbox = device.lists.lists().first().first { it.list.isInbox }.list.id
                println(device.tasks.create(inbox, TaskDraft(title)).id)
            }
            "delete" -> {
                val id = options.positional.getOrNull(1) ?: throw UsageError("delete needs a task ID")
                device.tasks.delete(id)
            }
            "tasks" -> for (t in device.tasks.allTasks().first()) {
                println("${if (t.isCompleted) "[x]" else "[ ]"} ${if (t.isSubtask) "    " else ""}${t.title}  (${t.id})")
            }
            "dump" -> device.dump().forEach(::println)
            "reschedule" -> {
                val args = options.positional.drop(1)
                if (args.size !in 2..3) throw UsageError("reschedule needs ID, DATE and maybe TIME")
                device.tasks.reschedule(args[0], LocalDate.parse(args[1]), args.getOrNull(2)?.let(LocalTime::parse))
            }
            "calendar" -> {
                val (from, to) = options.positional.drop(1).map(LocalDate::parse).takeIf { it.size == 2 }
                    ?: throw UsageError("calendar needs FROM and TO, as YYYY-MM-DD")
                for (day in device.dates.calendarRange(from, to, showCompleted = true).first()) {
                    val entries = day.entries.joinToString(" | ") { e ->
                        val mark = if (e.isGhost) "~" else if (e.task.isCompleted) "[x] " else ""
                        mark + e.task.title + (e.task.dueTime?.let { " $it" } ?: "")
                    }
                    println("${day.date}  $entries".trimEnd())
                }
            }
            else -> throw UsageError("unknown device command '$action'")
        }
    } finally {
        device.close()
    }
    return 0
}
