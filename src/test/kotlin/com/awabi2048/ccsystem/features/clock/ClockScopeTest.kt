package com.awabi2048.ccsystem.features.clock

import com.awabi2048.ccsystem.features.clock.command.ClockCommand
import com.awabi2048.ccsystem.features.clock.manager.ClockManager
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.UUID
import com.awabi2048.ccsystem.core.localization.EmbeddedLocalizationCatalog
import com.awabi2048.ccsystem.core.localization.EmbeddedLocalizedValue
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer

class ClockScopeTest {
    private val owner = UUID.randomUUID()
    private fun player(id: UUID = owner, world: String = "one", op: Boolean = false): Player {
        val bukkitWorld = Proxy.newProxyInstance(World::class.java.classLoader, arrayOf(World::class.java)) { _, method, _ ->
            if (method.name == "getKey") NamespacedKey.minecraft(world) else null
        } as World
        return Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getUniqueId" -> id
                "getName" -> "Tester"
                "getWorld" -> bukkitWorld
                "isOp" -> op
                "hasPermission" -> true
                else -> null
            }
        } as Player
    }

    private fun clock(scope: ClockManager.Scope, id: String = "test") = ClockManager.ActiveClock(
        id, ClockManager.ClockType.TIMER, id, "10s", 1L, Long.MAX_VALUE, false, "Tester",
        owner, scope, "minecraft:one"
    )

    private fun parse(sender: CommandSender, vararg args: String): Pair<*, *>? {
        val method = ClockCommand::class.java.getDeclaredMethod("parseTitleAndScope", Array<String>::class.java, CommandSender::class.java)
        method.isAccessible = true
        return method.invoke(ClockCommand(), args, sender) as Pair<*, *>?
    }

    @Test fun defaultsFollowOpStatus() {
        assertEquals(ClockManager.Scope.LOCAL, parse(player(), "timer", "10s")!!.second)
        assertEquals(ClockManager.Scope.GLOBAL, parse(player(op = true), "timer", "10s")!!.second)
    }

    @Test fun explicitScopeKeepsMultiwordAndBooleanMessages() {
        val parsed = parse(player(), "alarm", "10:00", "-t", "test", "true", "-s", "world")!!
        assertEquals("test true", parsed.first)
        assertEquals(ClockManager.Scope.WORLD, parsed.second)
        assertEquals("true", parse(player(), "timer", "10s", "-t", "true")!!.first)
    }

    @Test fun malformedScopeIsRejected() {
        for (tokens in listOf(arrayOf("-t"), arrayOf("-t", "-s", "local"), arrayOf("-s"), arrayOf("-s", "bad"), arrayOf("-s", "local", "extra"), arrayOf("-s", "local", "-s", "world"), arrayOf("-t", "a", "-t", "b"), arrayOf("plain", "title"), arrayOf("-x", "test"))) {
            assertNull(parse(player(), "timer", "10s", *tokens))
        }
    }

    @Test fun messageCompletionDoesNotSuggestBooleans() {
        val command = ClockCommand()
        assertEquals(listOf("-t", "-s"), command.onTabComplete(player(), nullCommand(), "clock", arrayOf("timer", "10s", "")))
        assertEquals(emptyList<String>(), command.onTabComplete(player(), nullCommand(), "clock", arrayOf("timer", "10s", "-t", "test", "")))
        assertEquals(listOf("local", "world", "global"), command.onTabComplete(player(op = true), nullCommand(), "clock", arrayOf("alarm", "10:00", "-s", "")))
    }

    private fun nullCommand() = object : org.bukkit.command.Command("clock") {
        override fun execute(sender: CommandSender, label: String, args: Array<out String>) = true
    }

    @Test fun visibilityUsesOwnerAndFixedWorld() {
        assertTrue(ClockManager.isVisibleTo(player(), clock(ClockManager.Scope.LOCAL)))
        assertFalse(ClockManager.isVisibleTo(player(UUID.randomUUID()), clock(ClockManager.Scope.LOCAL)))
        assertTrue(ClockManager.isVisibleTo(player(UUID.randomUUID()), clock(ClockManager.Scope.WORLD)))
        assertFalse(ClockManager.isVisibleTo(player(world = "two"), clock(ClockManager.Scope.WORLD)))
        assertTrue(ClockManager.isVisibleTo(player(world = "two"), clock(ClockManager.Scope.GLOBAL)))
    }

    @Test fun twoClockLimitCombinesAlarmAndTimerAndUsesUuid() {
        val field = ClockManager::class.java.getDeclaredField("activeClocks").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val clocks = field.get(ClockManager) as MutableMap<String, ClockManager.ActiveClock>
        try {
            clocks["a"] = clock(ClockManager.Scope.LOCAL, "a")
            assertFalse(ClockManager.hasReachedLimit(owner, "Renamed"))
            clocks["b"] = clock(ClockManager.Scope.GLOBAL, "b").copy(type = ClockManager.ClockType.ALARM)
            assertTrue(ClockManager.hasReachedLimit(owner, "Renamed"))
            assertFalse(ClockManager.hasReachedLimit(UUID.randomUUID(), "Tester"))
            clocks.remove("a")
            assertFalse(ClockManager.hasReachedLimit(owner, "Tester"))
        } finally { clocks.clear() }
    }

    private fun withClocks(vararg values: ClockManager.ActiveClock, run: () -> Unit) {
        val field = ClockManager::class.java.getDeclaredField("activeClocks").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val clocks = field.get(ClockManager) as MutableMap<String, ClockManager.ActiveClock>
        val previous = clocks.toMap()
        try {
            clocks.clear()
            values.forEach { clocks[it.id] = it }
            run()
        } finally { clocks.clear(); clocks.putAll(previous) }
    }

    private fun cancelTarget(sender: CommandSender, title: String = ""): ClockManager.ActiveClock? {
        val method = ClockCommand::class.java.getDeclaredMethod("findCancelTarget", CommandSender::class.java, String::class.java)
        method.isAccessible = true
        return method.invoke(ClockCommand(), sender, title) as ClockManager.ActiveClock?
    }

    @Test fun scopeLabelsUseRequestedJapaneseNamesAndColors() {
        val expected = mapOf(
            ClockManager.Scope.LOCAL to ("ローカル" to NamedTextColor.DARK_AQUA),
            ClockManager.Scope.WORLD to ("ワールド" to NamedTextColor.AQUA),
            ClockManager.Scope.GLOBAL to ("全体" to NamedTextColor.RED)
        )
        for ((scope, labelAndColor) in expected) {
            val (name, color) = labelAndColor
            val section = LegacyComponentSerializer.legacySection().deserialize(ClockManager.scopeLabel(scope))
            val chat = LegacyComponentSerializer.legacyAmpersand().deserialize(ClockManager.scopePlaceholder(scope))
            assertEquals(section, chat)
            assertEquals("[$name]", PlainTextComponentSerializer.plainText().serialize(chat))
            val segments = (listOf(chat) + chat.children()).filterIsInstance<TextComponent>()
            assertEquals(NamedTextColor.GOLD, segments.first { it.content() == "[" }.color())
            assertEquals(color, segments.first { it.content() == name }.color())
            assertEquals(NamedTextColor.GOLD, segments.first { it.content() == "]" }.color())
            assertTrue(ClockManager.scopeLabel(scope).endsWith("§r"))
        }
    }

    @Test fun listAndNotificationsStartWithScopeLabelInBothLocales() {
        for (locale in listOf("ja_jp", "en_us")) {
            for (key in listOf("clock.list_line", "clock.set_success", "clock.cancel_success", "clock.timer.started", "clock.timer.completed", "clock.alarm.started", "clock.alarm.completed")) {
                val template = (EmbeddedLocalizationCatalog.value(locale, key) as EmbeddedLocalizedValue.Text).value
                assertTrue(template.startsWith("%scope% "), "$locale $key")
                val rendered = LegacyComponentSerializer.legacyAmpersand().deserialize(template.replace("%scope%", ClockManager.scopePlaceholder(ClockManager.Scope.LOCAL)))
                assertTrue(PlainTextComponentSerializer.plainText().serialize(rendered).startsWith("[ローカル] "))
                assertFalse(template.contains("scope="))
            }
        }
    }

    @Test fun normalPlayerCanCancelOnlyTheirOwnClockRegardlessOfScope() {
        val mine = clock(ClockManager.Scope.WORLD, "mine").copy(worldKey = "minecraft:elsewhere")
        val other = clock(ClockManager.Scope.GLOBAL, "other").copy(setterId = UUID.randomUUID())
        withClocks(mine, other) {
            assertEquals(mine, cancelTarget(player(), "MINE"))
            assertNull(cancelTarget(player(), "other"))
            assertEquals(listOf("mine"), ClockCommand().onTabComplete(player(), nullCommand(), "clock", arrayOf("cancel", "")))
        }
    }

    @Test fun opRetainsExplicitManagementAndCompletionForOtherClocks() {
        val other = clock(ClockManager.Scope.LOCAL, "other").copy(setterId = UUID.randomUUID())
        withClocks(other) {
            assertEquals(other, cancelTarget(player(op = true), "other"))
            assertEquals(listOf("other"), ClockCommand().onTabComplete(player(op = true), nullCommand(), "clock", arrayOf("cancel", "")))
        }
    }

    @Test fun bareCancelSelectsOnlyOwnSingleClockForNormalAndOpPlayers() {
        val mine = clock(ClockManager.Scope.WORLD, "mine").copy(worldKey = "minecraft:elsewhere")
        val other = clock(ClockManager.Scope.GLOBAL, "other").copy(setterId = UUID.randomUUID())
        withClocks(mine, other) {
            assertEquals(mine, cancelTarget(player()))
            assertEquals(mine, cancelTarget(player(op = true)))
        }
    }

    @Test fun bareCancelDoesNotSelectOthersWhenNoOwnedClockExists() {
        val other = clock(ClockManager.Scope.GLOBAL, "other").copy(setterId = UUID.randomUUID())
        withClocks(other) {
            assertNull(cancelTarget(player()))
            assertNull(cancelTarget(player(op = true)))
        }
        withClocks {
            assertNull(cancelTarget(player()))
            assertNull(cancelTarget(player(op = true)))
        }
    }

    @Test fun bareCancelRequiresTitleWhenTwoOwnedClocksExist() {
        withClocks(clock(ClockManager.Scope.LOCAL, "one"), clock(ClockManager.Scope.GLOBAL, "two")) {
            assertNull(cancelTarget(player()))
            assertNull(cancelTarget(player(op = true)))
        }
    }

    @Test fun cancelCompletionHandlesMultiwordTitlesWithoutRepeatingTypedWords() {
        val mine = clock(ClockManager.Scope.LOCAL, "alpha beta gamma")
        val other = clock(ClockManager.Scope.GLOBAL, "alpha private").copy(setterId = UUID.randomUUID())
        withClocks(mine, other) {
            val command = ClockCommand()
            assertEquals(listOf("beta gamma"), command.onTabComplete(player(), nullCommand(), "clock", arrayOf("cancel", "alpha", "b")))
            assertEquals(listOf("gamma"), command.onTabComplete(player(), nullCommand(), "clock", arrayOf("cancel", "alpha", "beta", "")))
            assertEquals(mine, cancelTarget(player(), "alpha beta gamma"))
        }
    }

    @Test fun legacyClockOwnerStillUsesSavedNameForBareCancel() {
        val legacy = clock(ClockManager.Scope.GLOBAL, "legacy").copy(setterId = null)
        withClocks(legacy) {
            assertEquals(legacy, cancelTarget(player()))
            assertEquals(legacy, cancelTarget(player(op = true)))
        }
    }

    @Test fun titleIsOptionalForTimerAndAlarmAndScopeCanBeUsedAlone() {
        for (sub in listOf("timer", "alarm")) {
            assertEquals("", parse(player(), sub, "10s")!!.first)
            val scoped = parse(player(), sub, "10s", "-s", "world")!!
            assertEquals("", scoped.first)
            assertEquals(ClockManager.Scope.WORLD, scoped.second)
        }
    }

    @Test fun titleAndScopeOptionsWorkInEitherOrder() {
        val titleFirst = parse(player(), "timer", "10s", "-t", "two", "words", "-s", "world")
        val scopeFirst = parse(player(), "timer", "10s", "-s", "world", "-t", "two", "words")
        assertEquals(titleFirst, scopeFirst)
        assertEquals("two words", titleFirst!!.first)
    }

    @Test fun multipleUntitledClocksHaveNoTitleConflictButStillCountTowardLimit() {
        val first = clock(ClockManager.Scope.LOCAL, "a1b2c3d4").copy(title = "")
        val second = clock(ClockManager.Scope.WORLD, "b2c3d4e5").copy(title = "")
        withClocks(first, second) {
            assertFalse(ClockManager.hasTitleConflict(""))
            assertTrue(ClockManager.hasReachedLimit(owner, "Tester"))
            assertNull(cancelTarget(player()))
            assertEquals(first, cancelTarget(player(), "#a1b2c3d4"))
            assertEquals(second, cancelTarget(player(), "#b2c3d4e5"))
            assertEquals(listOf("#a1b2c3d4", "#b2c3d4e5"), ClockCommand().onTabComplete(player(), nullCommand(), "clock", arrayOf("cancel", "")))
        }
    }

    @Test fun idCancellationStillChecksOwnershipAndOpCanSpecifyOtherIds() {
        val other = clock(ClockManager.Scope.GLOBAL, "a1b2c3d4").copy(title = "", setterId = UUID.randomUUID())
        withClocks(other) {
            assertNull(cancelTarget(player(), "#a1b2c3d4"))
            assertEquals(emptyList<String>(), ClockCommand().onTabComplete(player(), nullCommand(), "clock", arrayOf("cancel", "")))
            assertEquals(other, cancelTarget(player(op = true), "#A1B2C3D4"))
        }
    }

    @Test fun bareCancelStillSelectsOwnSingleUntitledClock() {
        val mine = clock(ClockManager.Scope.LOCAL, "a1b2c3d4").copy(title = "")
        withClocks(mine) {
            assertEquals(mine, cancelTarget(player()))
            assertEquals(mine, cancelTarget(player(op = true)))
        }
    }

    @Test fun untitledBossBarHasOnlyScopePrefixAndNoFakeTitle() {
        val unnamed = clock(ClockManager.Scope.LOCAL).copy(title = "")
        assertEquals("§6[§3ローカル§6]§r ", ClockManager.bossBarPrefix(unnamed))
        assertEquals("§6[§3ローカル§6]§r test ", ClockManager.bossBarPrefix(unnamed.copy(title = "test")))
    }

    @Test fun untitledNotificationsDoNotHaveEmptyTitleQuotes() {
        for (locale in listOf("ja_jp", "en_us")) {
            for (key in listOf("clock.timer.started_untitled", "clock.timer.completed_untitled", "clock.alarm.started_untitled", "clock.alarm.completed_untitled")) {
                val template = (EmbeddedLocalizationCatalog.value(locale, key) as EmbeddedLocalizedValue.Text).value
                assertFalse(template.contains("%title%"))
                assertFalse(template.contains("「"))
                assertTrue(template.startsWith("%scope% "))
            }
        }
    }

    @Test fun completionOffersOnlyUnusedOptionsAndReservesHashTitlesForIdCancellation() {
        val command = ClockCommand()
        assertEquals(listOf("-s"), command.onTabComplete(player(), nullCommand(), "clock", arrayOf("timer", "10s", "-t", "test", "-")))
        assertEquals(listOf("-t"), command.onTabComplete(player(), nullCommand(), "clock", arrayOf("timer", "10s", "-s", "local", "")))
        val reserved = clock(ClockManager.Scope.LOCAL, "a1b2c3d4").copy(title = "#reserved")
        withClocks(reserved) {
            assertEquals(listOf("#a1b2c3d4"), command.onTabComplete(player(), nullCommand(), "clock", arrayOf("cancel", "")))
            assertEquals(reserved, cancelTarget(player(), "#a1b2c3d4"))
        }
    }
}
