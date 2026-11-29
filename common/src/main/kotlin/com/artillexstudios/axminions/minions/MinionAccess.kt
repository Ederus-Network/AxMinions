package com.artillexstudios.axminions.minions

import com.artillexstudios.axapi.utils.ItemBuilder
import com.artillexstudios.axapi.utils.StringUtils
import com.artillexstudios.axminions.AxMinionsPlugin
import com.artillexstudios.axminions.api.AxMinionsAPI
import com.artillexstudios.axminions.api.config.Config
import com.artillexstudios.axminions.api.config.Messages
import com.artillexstudios.axminions.api.minions.Minion
import com.artillexstudios.axminions.api.minions.miniontype.MinionTypes
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

/**
 * Ederus: who may do what with a minion, and the bulk actions of /minions list.
 * FULL = everything (owner, staff, or someone who can build there when only-owner-gui is off).
 * FRIEND = added with /minions add: collect what the sellers sold and add fuel, nothing else.
 */
object MinionAccess {
    enum class Level { FULL, FRIEND, NONE }

    private val MONEY_FORMAT = NumberFormat.getCompactNumberInstance(Locale.ENGLISH, NumberFormat.Style.SHORT)

    fun level(player: Player, minion: Minion): Level {
        if (minion.getOwnerUUID() == player.uniqueId) return Level.FULL
        if (player.hasPermission("axminions.*")) return Level.FULL
        if (!Config.ONLY_OWNER_GUI() && AxMinionsPlugin.integrations.getProtectionIntegration().canBuildAt(player, minion.getLocation())) return Level.FULL
        if (MinionFriends.has(minion.getOwnerUUID(), player.uniqueId)) return Level.FRIEND
        return Level.NONE
    }

    fun message(route: String, default: String): String {
        return AxMinionsAPI.INSTANCE.getMessages().get("friends.$route", default)
    }

    fun send(player: Player, route: String, default: String, vararg resolvers: TagResolver) {
        player.sendMessage(StringUtils.formatToString(Messages.PREFIX() + message(route, default), *resolvers))
    }

    fun money(amount: Double): String = MONEY_FORMAT.format(amount)

    /** Online player with that exact name, or one that already played here. Never asks Mojang. */
    fun findPlayer(name: String): org.bukkit.OfflinePlayer? {
        org.bukkit.Bukkit.getPlayerExact(name)?.let { return it }
        return org.bukkit.Bukkit.getOfflinePlayers().firstOrNull { it.name.equals(name, true) }
    }

    fun isSeller(minion: Minion): Boolean = minion.getType() == MinionTypes.getMinionTypes()["seller"]

    fun minionsOf(owner: UUID): List<Minion> {
        return Minions.getMinions()
            .filter { it.getOwnerUUID() == owner }
            .sortedWith(compareBy<Minion>({ it.getLocation().world?.name ?: "" }, { it.getLocation().blockX }, { it.getLocation().blockZ }, { it.getLocation().blockY }))
    }

    /**
     * Takes the money a seller holds. Goes to [player] (the one who clicks), or to the owner
     * when friends.money-to-owner is true and [player] is a friend. Returns what was paid, 0 if nothing.
     */
    fun collect(player: Player, minion: Minion): Double {
        if (!isSeller(minion)) return 0.0
        val stored = minion.getStorage()
        if (stored <= 0.0) return 0.0
        val economy = AxMinionsPlugin.integrations.getEconomyIntegration() ?: return 0.0
        val friend = minion.getOwnerUUID() != player.uniqueId
        val receiver: org.bukkit.OfflinePlayer = if (friend && MinionFriends.moneyToOwner()) minion.getOwner() ?: player else player
        minion.setStorage(0.0)
        economy.giveBalance(receiver, stored)
        AxMinionsPlugin.dataQueue.submit {
            AxMinionsPlugin.dataHandler.saveMinion(minion)
        }
        minion.updateInventories()
        return stored
    }

    /** Charge seconds one item of this stack gives, or null if it is not a fuel of charge.items. */
    fun fuelSeconds(item: ItemStack?): Int? {
        if (item == null || item.type.isAir) return null
        val section = Config.CHARGE_ITEMS()
        for (key in section.keys) {
            val fuel = ItemBuilder.create(section.getSection(key.toString())).get()
            if (fuel.isSimilar(item)) return section.getSection(key.toString()).getInt("charge")
        }
        return null
    }

    class FuelResult(val used: Int, val minions: Int, val seconds: Long)

    /**
     * Splits [stack] evenly (in charge time) among [minions], up to each one's max charge.
     * Only the items needed are taken from the stack. used = 0 means every minion was full.
     */
    fun fuelAll(stack: ItemStack, minions: List<Minion>): FuelResult {
        val perItem = fuelSeconds(stack)?.toLong() ?: return FuelResult(0, 0, 0)
        if (perItem <= 0 || stack.amount <= 0) return FuelResult(0, 0, 0)
        val now = System.currentTimeMillis()
        val max = Config.MAX_CHARGE() * 60L
        // Room left in each minion, in seconds
        val room = minions.map { it to (max - maxOf(0L, (it.getCharge() - now) / 1000L)).coerceAtLeast(0L) }
            .filter { it.second > 0 }
            .sortedBy { it.second }
        val totalRoom = room.sumOf { it.second }
        if (totalRoom <= 0) return FuelResult(0, 0, 0)
        // Whole items that fit, plus one more only if at least half of it is used: never wastes more than half
        val fit = totalRoom / perItem + if ((totalRoom % perItem) * 2 >= perItem) 1 else 0
        val used = minOf(stack.amount.toLong(), fit).toInt()
        if (used <= 0) return FuelResult(0, 0, 0)
        var pool = minOf(used * perItem, totalRoom)
        var left = room.size
        var given = 0L
        var charged = 0
        // Water filling: the fullest minions take less, the rest is shared among the emptier ones
        for ((minion, space) in room) {
            val share = pool / left
            val give = minOf(space, share + if (left == 1) pool - share else 0L)
            left--
            if (give <= 0) continue
            pool -= give
            given += give
            charged++
            if (minion.getCharge() < now) minion.setCharge(now + give * 1000L) else minion.setCharge(minion.getCharge() + give * 1000L)
            minion.updateInventories()
        }
        stack.amount = stack.amount - used
        return FuelResult(used, charged, given)
    }
}
