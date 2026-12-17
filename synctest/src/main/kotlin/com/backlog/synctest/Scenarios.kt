package com.backlog.synctest

import com.backlog.model.Priority
import com.backlog.model.RepeatFrom
import com.backlog.repo.IndentResult
import com.backlog.repo.TaskDraft
import com.backlog.sync.SyncErrorKind
import com.backlog.sync.SyncStatus
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private const val MINUTE = 60_000L
private const val DAY = 86_400_000L

private fun nextUtcMidnight() = (System.currentTimeMillis() / DAY + 1) * DAY

/** The scripted scenarios, in the order they run (3.4). */
val scenarios: List<Scenario> = listOf(
    Scenario("rename-vs-complete", "A rename on one device and a completion on the other both survive, in both arrival orders") {
        val mac = device("Mac")
        val phone = device("Phone")
        val list = mac.lists.create("Rename vs complete").id
        val first = mac.tasks.create(list, TaskDraft("Buy milk")).id
        val second = mac.tasks.create(list, TaskDraft("Buy bread")).id
        converge()

        mac.tasks.setTitle(first, "Buy oat milk")
        phone.tasks.complete(first)
        converge(mac, phone)
        phone.tasks.setTitle(second, "Buy rye bread")
        mac.tasks.complete(second)
        val s = converge(phone, mac)

        for ((id, title) in listOf(first to "Buy oat milk", second to "Buy rye bread")) {
            checkEqual(title, s.task(id).text("title"), "title of $id")
            check(s.task(id).long("completed_at") != null) { "$id lost its completion" }
        }
    },

    Scenario("delete-vs-edit", "An edit doesn't bring back a task deleted on the other device; a restore brings back the task, its sub-tasks and the edit") {
        val mac = device("Mac")
        val phone = device("Phone")
        val list = mac.lists.create("Delete vs edit").id
        val trip = mac.tasks.create(list, TaskDraft("Pack bags")).id
        val passport = mac.tasks.createSubtask(trip, "Passport").id
        val taxi = mac.tasks.create(list, TaskDraft("Book taxi")).id
        converge()

        mac.tasks.delete(trip) // takes the sub-task with it
        mac.tasks.delete(taxi)
        later()
        phone.tasks.setTitle(passport, "Passport and visa")
        phone.tasks.setTitle(taxi, "Book a taxi")
        var s = converge()
        for (id in listOf(trip, passport, taxi)) check(!s.task(id).isLive) { "the edit brought back $id" }
        checkEqual("Passport and visa", s.task(passport).text("title"), "the deleted sub-task's title")

        phone.tasks.restore(trip)
        mac.tasks.restore(taxi)
        s = converge()
        for (id in listOf(trip, passport, taxi)) check(s.task(id).isLive) { "$id wasn't restored" }
        checkEqual("Passport and visa", s.task(passport).text("title"), "the restored sub-task's title")
        checkEqual("Book a taxi", s.task(taxi).text("title"), "the restored task's title")
        checkEqual(trip, s.task(passport).text("parent_id"), "the restored sub-task's parent")
    },

    Scenario("notes-conflicts", "Concurrent notes edits keep both texts, in both arrival orders and over repeated rounds, with nothing copied twice") {
        val mac = device("Mac")
        val phone = device("Phone")
        val list = mac.lists.create("Notes conflicts").id
        for ((label, order) in listOf("Mac first" to listOf(mac, phone), "Phone first" to listOf(phone, mac))) {
            val id = mac.tasks.create(list, TaskDraft("Trip, $label", notesMd = "flights\nhotel")).id
            converge()
            suspend fun notes() = snapshot(mac).task(id).text("notes_md")!!

            // Round 1: the phone edits last, so it wins and the Mac writes the block.
            mac.tasks.setNotes(id, "flights\nhotel\ncar")
            later()
            phone.tasks.setNotes(id, "flights\nhotel\ntrain")
            converge(*order.toTypedArray())
            // Round 2, on the merged text: now the Mac edits last.
            val merged = notes()
            phone.tasks.setNotes(id, "$merged\nmaps")
            later()
            mac.tasks.setNotes(id, "$merged\nsnacks")
            val s = converge(*order.toTypedArray())

            val text = s.task(id).text("notes_md")!!
            val lines = text.lines()
            for (line in listOf("flights", "hotel", "car", "train", "maps", "snacks")) {
                val copies = lines.count { it == line }
                check(copies == 1) { "'$line' appears $copies times ($label), not once:\n$text" }
            }
            val blocks = lines.filter { it.startsWith("--- conflicting edit from ") }
            check(blocks.size == 2) { "${blocks.size} conflict blocks ($label), not 2:\n$text" }
            check(blocks[0].startsWith("--- conflicting edit from Mac,") && blocks[1].startsWith("--- conflicting edit from Phone,")) {
                "each round's loser should write its block ($label):\n$text"
            }
        }
    },

    Scenario("recurring-completed-twice", "The same instance completed offline on both devices, a day apart, makes one next instance in both repeat modes") {
        val mac = device("Mac")
        // The phone's clock reads a day later, so its completion falls on another day.
        // Its first sync learns the offset, so its HLC stamps stay true (D17).
        val phone = device("Phone", clockOffsetMillis = DAY)
        val today = Instant.fromEpochMilliseconds(mac.clock.nowMillis()).toLocalDateTime(TimeZone.UTC).date
        val list = mac.lists.create("Recurring").id
        val daily = mac.tasks.create(list, TaskDraft("Water plants", dueDate = today, rrule = "FREQ=DAILY")).id
        mac.tasks.createSubtask(daily, "Fertilise")
        val weekly = mac.tasks.create(list, TaskDraft("Clean desk", dueDate = today, rrule = "FREQ=WEEKLY", repeatFrom = RepeatFrom.COMPLETION)).id
        mac.tasks.createSubtask(weekly, "Wipe screen")
        converge()

        val nexts = mutableMapOf<String, String>()
        for (id in listOf(daily, weekly)) {
            val fromMac = mac.tasks.complete(id).nextInstanceId
            later()
            val fromPhone = phone.tasks.complete(id).nextInstanceId
            check(fromMac != null && fromMac == fromPhone) { "next instance ids differ for $id: $fromMac vs $fromPhone (D21)" }
            nexts[id] = fromMac!!
        }
        val s = converge()

        val open = s.tasks().filter { it.isLive && it.text("list_id") == list && it.text("parent_id") == null && it.long("completed_at") == null }
        checkEqual(nexts.values.toSet(), open.map { it.id }.toSet(), "open tasks in the list")
        for ((source, next) in nexts) {
            checkEqual(1, s.liveChildren(next).size, "sub-tasks copied to $next")
            checkEqual(s.task(source).text("series_id") ?: source, s.task(next).text("series_id"), "series of $next")
        }
        checkEqual(today.plus(DatePeriod(days = 1)).toString(), s.task(nexts.getValue(daily)).text("due_date"), "from-due next date")
        // From completion, each device counts from its own day; the phone's later completion wins.
        checkEqual(today.plus(DatePeriod(days = 8)).toString(), s.task(nexts.getValue(weekly)).text("due_date"), "from-completion next date")
    },

    Scenario("indents-to-three-levels", "Two indents that together would nest three levels deep are repaired to two (D14)") {
        val mac = device("Mac")
        val phone = device("Phone")
        val list = mac.lists.create("Indents").id
        val x = mac.tasks.create(list, TaskDraft("X")).id
        val y = mac.tasks.create(list, TaskDraft("Y")).id
        val z = mac.tasks.create(list, TaskDraft("Z")).id
        converge()

        val underX = mac.tasks.indent(y)
        check(underX is IndentResult.Indented && underX.parentId == x) { "Y should indent under X: $underX" }
        val underY = phone.tasks.indent(z)
        check(underY is IndentResult.Indented && underY.parentId == y) { "Z should indent under Y: $underY" }
        val s = converge()

        checkEqual(x, s.task(y).text("parent_id"), "Y's parent")
        checkEqual(x, s.task(z).text("parent_id"), "Z's parent (moved to its grandparent)")
    },

    Scenario("list-deleted-while-adding", "A task added to a list another device deleted moves to the Inbox, with its sub-task (D14)") {
        val mac = device("Mac")
        val phone = device("Phone")
        val list = mac.lists.create("Groceries").id
        val eggs = mac.tasks.create(list, TaskDraft("Eggs")).id
        converge()
        val inbox = inboxId(mac)

        mac.lists.delete(list)
        val bread = phone.tasks.create(list, TaskDraft("Bread")).id
        val sourdough = phone.tasks.createSubtask(bread, "Sourdough").id
        val s = converge()

        check(!s.list(list).isLive) { "the list came back" }
        check(!s.task(eggs).isLive) { "the delete didn't take the task it knew" }
        for (id in listOf(bread, sourdough)) {
            check(s.task(id).isLive) { "$id was lost" }
            checkEqual(inbox, s.task(id).text("list_id"), "$id's list")
        }
        checkEqual(bread, s.task(sourdough).text("parent_id"), "the sub-task's parent")
    },

    Scenario("purge-offline-past-horizon", "A device away while tombstones were purged rebases: nothing it held of them comes back, and what it made offline survives (6.1)") {
        val mac = device("Mac")
        val phone = device("Phone")
        val tablet = device("Tablet")
        val list = mac.lists.create("Purge").id
        val doomed = mac.lists.create("Purge, doomed").id
        val gone = mac.tasks.create(list, TaskDraft("Deleted while the tablet was away")).id
        mac.tasks.setField(gone, "ticket", "BL-42")
        val stays = mac.tasks.create(list, TaskDraft("Stays")).id
        converge()

        // The tablet goes away. The Mac deletes a task and a list; the phone sees it.
        mac.tasks.delete(gone)
        mac.lists.delete(doomed)
        converge(mac, phone)
        // Offline, the tablet edits the deleted task, adds to the deleted list
        // and to one that stays, and edits a live task.
        tablet.tasks.setTitle(gone, "Edited on the tablet, offline")
        val inDoomed = tablet.tasks.create(doomed, TaskDraft("Made offline in the doomed list")).id
        val fresh = tablet.tasks.create(list, TaskDraft("Made offline")).id
        tablet.tasks.setTitle(stays, "Stays, edited offline")

        // The tablet is forgotten (with earlier scenarios' devices), the
        // tombstones age past the Worker's purge age, and the others purge.
        check(mac.forget(tablet.id)) { "the Worker didn't know the tablet" }
        note("forgot the tablet and ${forgetOtherScenarios(mac)} earlier scenarios' devices")
        waitToPurge(snapshot(mac).list(doomed).stampMillis("deleted_at"))
        settle(mac, phone)
        // The Worker counts a pull's `since`, so one more cycle records that both have everything.
        mac.syncOk()
        phone.syncOk()
        val purgedOnMac = mac.purge()
        val purgedOnPhone = phone.purge()
        check(purgedOnMac > 0 && purgedOnMac == purgedOnPhone) { "purged $purgedOnMac rows on the Mac, $purgedOnPhone on the phone" }
        for (d in listOf(mac, phone)) {
            val s = snapshot(d)
            check(!s.has("task", gone) && !s.has("list", doomed)) { "$d still has a purged row" }
        }
        // Nothing of it is left on the Worker: a new device doesn't get it.
        check(!snapshot(device("Fresh")).has("task", gone)) { "a new device bootstrapped the purged task" }

        // The tablet comes back, behind the purge.
        val r = tablet.syncOk()
        check(r.purged > 0) { "the tablet didn't drop the purged rows: $r" }
        note("the tablet rebased: pulled ${r.pulled}, dropped ${r.purged} purged rows, pushed ${r.pushed}")
        val s = converge()
        check(!s.has("task", gone)) { "the purged task came back" }
        check(!s.has("list", doomed)) { "the purged list came back" }
        checkEqual("Made offline", s.task(fresh).text("title"), "the task made offline")
        checkEqual(list, s.task(fresh).text("list_id"), "its list")
        checkEqual(inboxId(mac), s.task(inDoomed).text("list_id"), "the task made in the purged list (moved to the Inbox)")
        checkEqual("Stays, edited offline", s.task(stays).text("title"), "the live task's offline edit")
    },

    Scenario("purge-forgotten-device", "A device that hasn't pulled a tombstone holds its purge back; once forgotten it doesn't, and it rebases when it returns (6.1)") {
        val mac = device("Mac")
        val phone = device("Phone")
        note("forgot ${forgetOtherScenarios(mac)} earlier scenarios' devices")
        val list = mac.lists.create("Forgotten").id
        val gone = mac.tasks.create(list, TaskDraft("Deleted")).id
        converge()

        mac.tasks.delete(gone)
        waitToPurge(snapshot(mac).task(gone).stampMillis("deleted_at"))
        // Push, pull it back, then a pull from past it, which the Worker records.
        repeat(3) { mac.syncOk() }
        checkEqual(0, mac.purge(), "rows purged while the phone hasn't pulled the delete")
        check(snapshot(mac).has("task", gone)) { "the Mac dropped a tombstone the Worker kept" }
        val phoneSeen = mac.syncedDevices().single { it.id == phone.id }
        note("held back by the phone, whose last pull is ${phoneSeen.lastPullSeq}")

        check(mac.forget(phone.id)) { "the Worker didn't know the phone" }
        val purged = mac.purge()
        check(purged > 0) { "nothing purged once the phone was forgotten" }
        check(mac.syncedDevices().none { it.id == phone.id }) { "the phone is still listed" }

        val r = phone.syncOk()
        check(r.purged > 0) { "the phone didn't drop the purged task: $r" }
        check(phone.syncedDevices().any { it.id == phone.id }) { "the phone wasn't counted again after syncing" }
        val s = converge()
        check(!s.has("task", gone)) { "the purged task came back" }
    },
    Scenario("clock-10-min-fast", "Edits from a clock 10 min fast are refused, re-stamped and accepted; later edits need no re-stamp (D17)") {
        val mac = device("Mac")
        val phone = device("Phone")
        val list = mac.lists.create("Fast clock").id
        val task = mac.tasks.create(list, TaskDraft("Call plumber")).id
        converge()

        phone.clock.offsetMillis = 10 * MINUTE
        phone.tasks.setTitle(task, "Call the plumber")
        val fast = snapshot(phone).task(task).stampMillis("title")
        check(fast > System.currentTimeMillis() + 9 * MINUTE) { "the edit should be stamped 10 min ahead" }

        val r = phone.syncOk()
        check(r.restamped >= 1) { "nothing was re-stamped: $r" }
        val fixed = snapshot(phone).task(task).stampMillis("title")
        check(fixed <= System.currentTimeMillis() + 5 * MINUTE + 5_000) { "the re-stamp is still past the server's limit" }
        note("re-stamped ${r.restamped} field(s) from +${(fast - System.currentTimeMillis()) / 1000} s to +${(fixed - System.currentTimeMillis()) / 1000} s")

        mac.tasks.setNotes(task, "number on the fridge")
        phone.tasks.setPriority(task, Priority.HIGH)
        val again = phone.syncOk()
        checkEqual(0, again.restamped, "re-stamps once the offset is known")
        val s = converge()
        checkEqual("Call the plumber", s.task(task).text("title"), "title")
        checkEqual("number on the fridge", s.task(task).text("notes_md"), "notes")
        checkEqual(Priority.HIGH.level.toLong(), s.task(task).long("priority"), "priority")
    },

    Scenario("forced-429", "D1's daily limit pauses a device until 00:00 UTC, even when forced, and its edits sync once it ends") {
        val mac = device("Mac")
        val phone = device("Phone")
        val list = mac.lists.create("Daily limit").id
        val task = mac.tasks.create(list, TaskDraft("Renew passport")).id
        converge()

        phone.devFail = "d1-daily-write"
        phone.tasks.setTitle(task, "Renew passport, edited during the limit")
        mac.tasks.setNotes(task, "photo booth first")
        mac.syncOk()

        val sent = phone.requests.size
        val before = nextUtcMidnight()
        val r = phone.sync()
        val after = nextUtcMidnight()
        val failed = r.status as? SyncStatus.Failed ?: throw ScenarioFailure("the phone synced through the limit: ${r.status}")
        checkEqual(SyncErrorKind.RATE_LIMITED, failed.kind, "error kind")
        // `after` differs only if the call spanned midnight.
        check(failed.retryAt == before || failed.retryAt == after) { "retry at ${failed.retryAt}, expected the next 00:00 UTC, $before" }
        checkEqual(listOf("GET /v1/pull"), phone.requests.drop(sent), "requests in the failed cycle (no push after a 429)")

        val forced = phone.sync(force = true)
        check(!forced.ran) { "a forced sync ran during the pause" }
        checkEqual(sent + 1, phone.requests.size, "requests sent during the pause")
        note("paused until ${Instant.fromEpochMilliseconds(failed.retryAt!!)}; a forced sync sent nothing")

        // Midnight UTC: the limit resets. The pause lives in the engine, so a
        // relaunched one stands in for the next day.
        phone.devFail = null
        phone.relaunch()
        val s = converge()
        checkEqual("Renew passport, edited during the limit", s.task(task).text("title"), "the edit made during the limit")
        checkEqual("photo booth first", s.task(task).text("notes_md"), "the other device's edit")
    },

    Scenario("bootstrap-5000-fields", "A fresh device bootstraps about 5,000 fields from since=0, page by page") {
        val mac = device("Mac")
        val list = mac.lists.create("Bulk").id
        val today = LocalDate(2026, 12, 7)
        suspend fun bulk(i: Int) = mac.tasks.create(
            list,
            TaskDraft("Bulk task $i", priority = Priority.entries[i % 4], dueDate = today.plus(DatePeriod(days = i % 30)), notesMd = "note $i"),
        ).id
        val firstId = bulk(0)
        val perTask = snapshot(mac).task(firstId).fields.count { !it.hlc.startsWith("0000000000000-") }
        val count = (5_000 + perTask - 1) / perTask
        for (i in 1 until count) bulk(i)

        val pushesBefore = mac.requests.count { it == "POST /v1/push" }
        val pushed = mac.syncOk()
        val pushes = mac.requests.count { it == "POST /v1/push" } - pushesBefore
        check(pushed.accepted >= 5_000) { "only ${pushed.accepted} fields accepted" }
        check(pushes >= 10) { "5,000 fields went in $pushes pushes; expected batches of 500" }

        val fresh = device("Fresh", bootstrap = false)
        val started = System.nanoTime()
        val r = fresh.syncOk()
        val ms = (System.nanoTime() - started) / 1_000_000
        val pulls = fresh.requests.count { it == "GET /v1/pull" }
        check(r.pulled >= pushed.accepted) { "pulled ${r.pulled}, fewer than the ${pushed.accepted} pushed" }
        check(pulls >= (r.pulled + 499) / 500) { "${r.pulled} fields in $pulls pulls" }
        note("$count tasks × $perTask fields: ${pushed.accepted} pushed in $pushes batches; the fresh device pulled ${r.pulled} in $pulls pages, in $ms ms")
        converge()
    },

)
