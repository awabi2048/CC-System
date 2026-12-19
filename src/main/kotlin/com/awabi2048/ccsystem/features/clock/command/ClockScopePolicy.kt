package com.awabi2048.ccsystem.features.clock.command

import org.bukkit.Bukkit
import org.bukkit.entity.Player

/** Optional reverse integration: MWM depends on CC-System, so resolve its public API lazily. */
object ClockScopePolicy {
    fun canUseWorld(player: Player): Boolean {
        if (player.isOp) return true
        val plugin = Bukkit.getPluginManager().getPlugin("MyWorldManager")
            ?.takeIf { it.isEnabled } ?: return false
        return runCatching {
            val loader = plugin.javaClass.classLoader
            val api = loader.loadClass("me.awabi2048.myworldmanager.api.MyWorldManagerApi")
            val repositoryType = loader.loadClass("me.awabi2048.myworldmanager.api.service.ApiWorldRepository")
            val instance = api.getField("INSTANCE").get(null)
            val repository = api.getMethod("getWorldRepository").invoke(instance) ?: return false
            val world = repositoryType.getMethod("findByWorldKey", String::class.java)
                .invoke(repository, player.world.key.toString()) ?: return false
            val type = world.javaClass
            val uuid = player.uniqueId
            type.getMethod("getOwner").invoke(world) == uuid ||
                (type.getMethod("getMembers").invoke(world) as Collection<*>).contains(uuid) ||
                (type.getMethod("getModerators").invoke(world) as Collection<*>).contains(uuid)
        }.getOrDefault(false)
    }
}
