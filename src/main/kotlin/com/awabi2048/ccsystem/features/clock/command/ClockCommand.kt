package com.awabi2048.ccsystem.features.clock.command

import com.awabi2048.ccsystem.core.config.LanguageManager
import com.awabi2048.ccsystem.features.clock.manager.ClockManager
import org.bukkit.command.Command
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.command.TabCompleter
import org.bukkit.entity.Player
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ClockCommand : CommandExecutor, TabCompleter {

    private val durationRegex = Regex("^(\\d+)([smhSMH])$")
    private val timeRegex = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")
    private val maxDurationMillis = 24L * 60L * 60L * 1000L
    private val serverZoneId: ZoneId = ZoneId.systemDefault()

    override fun onCommand(
        sender: CommandSender,
        command: Command,
        label: String,
        args: Array<out String>
    ): Boolean {
        val player = sender as? Player

        if (!hasPermission(sender)) {
            sender.sendMessage(LanguageManager.getMessage(player, "no_permission"))
            return true
        }

        if (args.isEmpty()) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.usage.main"))
            return true
        }

        when (args[0].lowercase()) {
            "timer" -> handleTimer(sender, player, args)
            "alarm" -> handleAlarm(sender, player, args)
            "list" -> handleList(sender, player)
            "cancel" -> handleCancel(sender, player, args)
            else -> sender.sendMessage(LanguageManager.getMessage(player, "clock.usage.main"))
        }
        return true
    }

    private fun handleTimer(sender: CommandSender, player: Player?, args: Array<out String>) {
        if (args.size < 2) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.usage.timer"))
            return
        }

        val durationMillis = parseDurationMillis(args[1])
        if (durationMillis == null) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.invalid_duration_format"))
            return
        }

        if (durationMillis < 1000L || durationMillis >= maxDurationMillis) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.duration_out_of_range"))
            return
        }

        val titleAndScope = parseTitleAndScope(args, sender)
        if (titleAndScope == null) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.usage.timer"))
            return
        }

        val (title, scope) = titleAndScope
        if (!validateCreation(sender, player, scope)) return

        val durationLabel = formatDurationLabel(args[1])
        val created = ClockManager.createTimer(
            title = title,
            durationMillis = durationMillis,
            durationLabel = durationLabel,
            forceBar = false,
            setterName = sender.name,
            setterId = player?.uniqueId,
            scope = scope,
            worldKey = player?.world?.key?.toString()
        )
        if (created == null) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.title_conflict", "title" to title))
            return
        }

        sender.sendMessage(
            LanguageManager.getMessage(player, "clock.set_success", "id" to created.id, "scope" to ClockManager.scopePlaceholder(created.scope))
        )
    }

    private fun handleAlarm(sender: CommandSender, player: Player?, args: Array<out String>) {
        if (args.size < 2) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.usage.alarm"))
            return
        }

        val alarmTime = parseAlarmTime(args[1])
        if (alarmTime == null) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.invalid_time_format"))
            return
        }

        val now = LocalDateTime.now(serverZoneId)
        val target = now.toLocalDate().atTime(alarmTime)
        if (!target.isAfter(now)) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.alarm_not_future"))
            return
        }

        val titleAndScope = parseTitleAndScope(args, sender)
        if (titleAndScope == null) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.usage.alarm"))
            return
        }

        val (title, scope) = titleAndScope
        if (!validateCreation(sender, player, scope)) return

        val triggerMillis = target.atZone(serverZoneId).toInstant().toEpochMilli()
        val alarmLabel = ClockManager.formatAlarmLabelFromEpochMillis(triggerMillis)
        val created = ClockManager.createAlarm(
            title = title,
            triggerEpochMillis = triggerMillis,
            alarmLabel = alarmLabel,
            forceBar = false,
            setterName = sender.name,
            setterId = player?.uniqueId,
            scope = scope,
            worldKey = player?.world?.key?.toString()
        )
        if (created == null) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.title_conflict", "title" to title))
            return
        }

        sender.sendMessage(
            LanguageManager.getMessage(player, "clock.set_success", "id" to created.id, "scope" to ClockManager.scopePlaceholder(created.scope))
        )
    }

    private fun handleList(sender: CommandSender, player: Player?) {
        val clocks = visibleClocks(sender)
        if (clocks.isEmpty()) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.list_empty"))
            return
        }

        sender.sendMessage(LanguageManager.getMessageWithoutPrefix(player, "clock.list_header"))
        for (clock in clocks) {
            val typeLabel = when (clock.type) {
                ClockManager.ClockType.TIMER -> LanguageManager.getRawString(player, "clock.type.timer")
                ClockManager.ClockType.ALARM -> LanguageManager.getRawString(player, "clock.type.alarm")
            }
            val remaining = formatRemaining(ClockManager.getRemainingMillis(clock))
            val scope = ClockManager.scopePlaceholder(clock.scope)
            sender.sendMessage(
                LanguageManager.getMessageWithoutPrefix(
                    player,
                    "clock.list_line",
                    "id" to clock.id,
                    "type" to typeLabel,
                    "arg" to clock.argLabel,
                    "title" to clock.title.ifBlank { LanguageManager.getRawString(player, "clock.untitled") },
                    "remaining" to remaining,
                    "scope" to scope
                )
            )
        }
    }

    private fun handleCancel(sender: CommandSender, player: Player?, args: Array<out String>) {
        val targetTitle = args.drop(1).joinToString(" ").trim()
        if (targetTitle.isEmpty() && ownedClocks(sender).size != 1) {
            val key = if (ownedClocks(sender).isEmpty()) "clock.cancel_none_owned" else "clock.cancel_title_required"
            sender.sendMessage(LanguageManager.getMessage(player, key))
            return
        }
        val target = findCancelTarget(sender, targetTitle)
        val canceled = target?.let { ClockManager.cancel(it.id) }
        if (canceled == null) {
            sender.sendMessage(LanguageManager.getMessage(player, "clock.cancel_not_found", "title" to targetTitle))
            return
        }

        val canceledLabel = canceled.title.ifBlank { "#${canceled.id}" }
        sender.sendMessage(LanguageManager.getMessage(player, "clock.cancel_success", "title" to canceledLabel, "scope" to ClockManager.scopePlaceholder(canceled.scope)))
    }

    private fun ownedClocks(sender: CommandSender): List<ClockManager.ActiveClock> =
        ClockManager.getActiveClocks().filter { ClockManager.isOwner(it, (sender as? Player)?.uniqueId, sender.name) }

    private fun cancelCandidates(sender: CommandSender): List<ClockManager.ActiveClock> =
        ClockManager.getActiveClocks().filter { canManage(sender, it) }

    private fun findCancelTarget(sender: CommandSender, title: String): ClockManager.ActiveClock? =
        if (title.isBlank()) ownedClocks(sender).singleOrNull()
        else cancelCandidates(sender).firstOrNull {
            if (title.startsWith("#")) it.id.equals(title.drop(1), ignoreCase = true)
            else it.title.equals(title, ignoreCase = true)
        }

    private fun cancelCompletion(clock: ClockManager.ActiveClock): String =
        if (clock.title.isBlank() || clock.title.startsWith("#")) "#${clock.id}" else clock.title

    private fun parseDurationMillis(raw: String): Long? {
        val match = durationRegex.matchEntire(raw.trim()) ?: return null
        val value = match.groupValues[1].toLongOrNull() ?: return null
        val unit = match.groupValues[2].lowercase()
        if (value <= 0L) {
            return null
        }
        return when (unit) {
            "s" -> if (value >= maxDurationMillis / 1000L) maxDurationMillis else value * 1000L
            "m" -> if (value >= maxDurationMillis / (60L * 1000L)) maxDurationMillis else value * 60L * 1000L
            "h" -> if (value >= maxDurationMillis / (60L * 60L * 1000L)) maxDurationMillis else value * 60L * 60L * 1000L
            else -> null
        }
    }

    private fun formatDurationLabel(raw: String): String {
        val match = durationRegex.matchEntire(raw.trim()) ?: return raw
        val value = match.groupValues[1]
        val unit = match.groupValues[2].lowercase()
        return when (unit) {
            "s" -> "${value}秒"
            "m" -> "${value}分"
            "h" -> "${value}時間"
            else -> raw
        }
    }

    private fun parseAlarmTime(raw: String): LocalTime? {
        val trimmed = raw.trim()
        if (!timeRegex.matches(trimmed)) {
            return null
        }
        val parts = trimmed.split(":")
        if (parts.size != 2) {
            return null
        }
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        return runCatching { LocalTime.of(hour, minute) }.getOrNull()
    }

    private fun parseTitleAndScope(args: Array<out String>, sender: CommandSender): Pair<String, ClockManager.Scope>? {
        val tokens = args.drop(2)
        var title = ""
        var scope = if (sender.isOp) ClockManager.Scope.GLOBAL else ClockManager.Scope.LOCAL
        var hasTitle = false
        var hasScope = false
        var index = 0
        while (index < tokens.size) {
            when (tokens[index]) {
                "-t" -> {
                    if (hasTitle) return null
                    hasTitle = true
                    val start = ++index
                    while (index < tokens.size && tokens[index] != "-t" && tokens[index] != "-s") index++
                    title = tokens.subList(start, index).joinToString(" ").trim().take(64)
                    if (title.isBlank()) return null
                }
                "-s" -> {
                    if (hasScope || index + 1 >= tokens.size) return null
                    hasScope = true
                    scope = runCatching { ClockManager.Scope.valueOf(tokens[index + 1].uppercase(java.util.Locale.ROOT)) }.getOrNull() ?: return null
                    index += 2
                }
                else -> return null
            }
        }
        return title to scope
    }

    private fun validateCreation(sender: CommandSender, player: Player?, scope: ClockManager.Scope): Boolean {
        val allowed = when (scope) {
            ClockManager.Scope.LOCAL -> player != null
            ClockManager.Scope.WORLD -> player != null && ClockScopePolicy.canUseWorld(player)
            ClockManager.Scope.GLOBAL -> sender.isOp
        }
        val error = when {
            !allowed -> "clock.scope_denied"
            ClockManager.hasReachedLimit(player?.uniqueId, sender.name) -> "clock.limit_reached"
            else -> return true
        }
        sender.sendMessage(LanguageManager.getMessage(player, error))
        return false
    }

    private fun canManage(sender: CommandSender, clock: ClockManager.ActiveClock): Boolean =
        sender.isOp || ClockManager.isOwner(clock, (sender as? Player)?.uniqueId, sender.name)

    private fun visibleClocks(sender: CommandSender): List<ClockManager.ActiveClock> =
        ClockManager.getActiveClocks().filter { sender.isOp || (sender is Player && (ClockManager.isVisibleTo(sender, it) || ClockManager.isOwner(it, sender.uniqueId, sender.name))) }

    private fun hasPermission(sender: CommandSender): Boolean {
        return sender.hasPermission("cc-system.clock.set") ||
            sender.hasPermission("cc-system.admin") ||
            sender.hasPermission("cc-system.*") ||
            sender.isOp
    }

    private fun formatRemaining(remainingMillis: Long): String {
        val totalSeconds = (remainingMillis / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format("%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    override fun onTabComplete(
        sender: CommandSender,
        command: Command,
        alias: String,
        args: Array<out String>
    ): List<String> {
        if (!hasPermission(sender)) {
            return emptyList()
        }

        if (args.size == 1) {
            return listOf("timer", "alarm", "list", "cancel")
                .filter { it.startsWith(args[0], ignoreCase = true) }
        }

        val sub = args[0].lowercase()
        if (args.size == 2) {
            return when (sub) {
                "timer" -> listOf("10s", "5m", "30m", "1h").filter { it.startsWith(args[1], ignoreCase = true) }
                "alarm" -> listOf("07:00", "12:00", "21:30").filter { it.startsWith(args[1], ignoreCase = true) }
                "cancel" -> cancelCandidates(sender).map { cancelCompletion(it) }.distinct().filter {
                    it.startsWith(args[1], ignoreCase = true)
                }

                else -> emptyList()
            }
        }

        if (sub == "cancel" && args.size >= 3) {
            val input = args.drop(1).joinToString(" ")
            val consumed = args.drop(1).dropLast(1).joinToString(" ").length + 1
            return cancelCandidates(sender).map { cancelCompletion(it) }.distinct()
                .filter { it.startsWith(input, ignoreCase = true) }
                .map { it.drop(consumed) }
        }

        if ((sub == "timer" || sub == "alarm") && args.size >= 3) {
            if (args[args.lastIndex - 1] == "-s" && args.drop(2).count { it == "-s" } == 1) {
                val scopes = mutableListOf<String>()
                if (sender is Player) scopes.add("local")
                if (sender is Player && ClockScopePolicy.canUseWorld(sender)) scopes.add("world")
                if (sender.isOp) scopes.add("global")
                return scopes.filter { it.startsWith(args.last(), ignoreCase = true) }
            }
            val previous = args.drop(2).dropLast(1)
            val insideTitle = previous.lastIndexOf("-t") > previous.lastIndexOf("-s")
            if (args.last().startsWith("-") || (args.last().isEmpty() && !insideTitle)) {
                return listOf("-t", "-s").filter { it !in previous && it.startsWith(args.last()) }
            }
        }

        return emptyList()
    }
}
