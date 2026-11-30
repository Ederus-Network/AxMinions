package com.artillexstudios.axminions.commands

import com.artillexstudios.axapi.scheduler.Scheduler
import com.artillexstudios.axapi.utils.ItemBuilder
import com.artillexstudios.axapi.utils.StringUtils
import com.artillexstudios.axminions.AxMinionsPlugin
import com.artillexstudios.axminions.api.AxMinionsAPI
import com.artillexstudios.axminions.api.config.Config
import com.artillexstudios.axminions.api.config.Messages
import com.artillexstudios.axminions.api.data.DataHandler
import com.artillexstudios.axminions.api.minions.miniontype.MinionType
import com.artillexstudios.axminions.api.minions.miniontype.MinionTypes
import com.artillexstudios.axminions.api.utils.fastFor
import com.artillexstudios.axminions.converter.LitMinionsConverter
import com.artillexstudios.axminions.gui.MyMinionsMenu
import com.artillexstudios.axminions.integrations.island.SuperiorSkyBlock2Integration
import com.artillexstudios.axminions.minions.Minions
import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.Chunk
import org.bukkit.OfflinePlayer
import org.bukkit.World.Environment
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import revxrsal.commands.annotation.*
import revxrsal.commands.bukkit.annotation.CommandPermission
import java.util.concurrent.CompletableFuture

@Command("axminions", "minion", "minions")
class AxMinionsCommand {

    // Player command (/minions list), open to everyone: every minion you own;
    // clicking one opens its own GUI as if it had been right clicked
    @Subcommand("list")
    @Description("List your minions and open their menus remotely")
    fun list(player: Player) {
        // Ederus: with no minions of your own, friends' minions may still be there
        if (MyMinionsMenu.ownedMinions(player).isEmpty() &&
            com.artillexstudios.axminions.minions.MinionFriends.ownersFor(player.uniqueId).isEmpty()) {
            player.sendMessage(StringUtils.formatToString(Messages.PREFIX() + MyMinionsMenu.message("empty", "<red>No tienes minions colocados.")))
            return
        }

        MyMinionsMenu(player).open()
    }

    // Ederus: friends can collect what your sellers sold and add fuel, nothing else
    @Subcommand("add")
    @Description("Let a friend collect and add fuel to your minions")
    @AutoComplete("@onlinePlayers")
    fun addFriend(player: Player, name: String) {
        val access = com.artillexstudios.axminions.minions.MinionAccess
        val friends = com.artillexstudios.axminions.minions.MinionFriends
        val online = org.bukkit.Bukkit.getPlayerExact(name)
        val target: OfflinePlayer? = access.findPlayer(name)
        if (target == null) {
            access.send(player, "not-found", "<red>No encontramos a ese jugador.")
            return
        }
        val targetName = target.name ?: name
        val who = Placeholder.unparsed("player", targetName)
        try {
            when (friends.add(player.uniqueId, player.name, target.uniqueId, targetName)) {
                com.artillexstudios.axminions.minions.MinionFriends.Result.SELF -> access.send(player, "self", "<red>No puedes agregarte a ti mismo.")
                com.artillexstudios.axminions.minions.MinionFriends.Result.ALREADY -> access.send(player, "already", "<#FFCC00><player> ya tiene acceso a tus minions.", who)
                com.artillexstudios.axminions.minions.MinionFriends.Result.FULL -> access.send(player, "full", "<red>Ya tienes <max> amigos. Quita uno con /minions remove.", Placeholder.unparsed("max", friends.max().toString()))
                else -> {
                    access.send(player, "added", "<#33FF33><player> ya puede recolectar lo vendido y poner combustible a tus minions.", who)
                    if (online != null) access.send(online, "added-you", "<#33FF33><player> te dio acceso a sus minions. Míralos en /minions list.", Placeholder.unparsed("player", player.name))
                }
            }
        } catch (e: IllegalStateException) {
            access.send(player, "save-failed", "<red>No se pudo guardar. Inténtalo de nuevo.")
        }
    }

    @Subcommand("remove")
    @Description("Take away a friend's access to your minions")
    @AutoComplete("@minionFriends")
    fun removeFriend(player: Player, name: String) {
        val access = com.artillexstudios.axminions.minions.MinionAccess
        val friends = com.artillexstudios.axminions.minions.MinionFriends
        var target: java.util.UUID? = null
        var targetName = name
        for ((uuid, saved) in friends.friendsOf(player.uniqueId)) {
            if (saved.equals(name, true)) {
                target = uuid
                targetName = saved
            }
        }
        if (target == null) {
            target = access.findPlayer(name)?.uniqueId
        }
        val who = Placeholder.unparsed("player", targetName)
        try {
            if (target == null || friends.remove(player.uniqueId, target) != com.artillexstudios.axminions.minions.MinionFriends.Result.REMOVED) {
                access.send(player, "missing", "<red><player> no tiene acceso a tus minions.", who)
                return
            }
        } catch (e: IllegalStateException) {
            access.send(player, "save-failed", "<red>No se pudo guardar. Inténtalo de nuevo.")
            return
        }
        access.send(player, "removed", "<#FFCC00>Le quitaste a <player> el acceso a tus minions.", who)
        val online = org.bukkit.Bukkit.getPlayer(target) ?: return
        val open = online.openInventory.topInventory.holder
        if ((open is MyMinionsMenu && open.owner == player.uniqueId) ||
            (open is com.artillexstudios.axminions.gui.FuelMenu && open.owner == player.uniqueId) ||
            (open is com.artillexstudios.axminions.api.minions.Minion && open.getOwnerUUID() == player.uniqueId)) {
            online.closeInventory()
        }
        access.send(online, "removed-you", "<#FFCC00><player> te quitó el acceso a sus minions.", Placeholder.unparsed("player", player.name))
    }

    @Subcommand("friends")
    @Description("List the friends that can help with your minions")
    fun friends(player: Player) {
        val access = com.artillexstudios.axminions.minions.MinionAccess
        val friends = com.artillexstudios.axminions.minions.MinionFriends
        val given = friends.friendsOf(player.uniqueId)
        val owners = friends.ownersFor(player.uniqueId)
        if (given.isEmpty()) {
            access.send(player, "list-empty", "<gray>No le diste acceso a nadie. Agrega a un amigo con /minions add.")
        } else {
            access.send(player, "list", "<white>Amigos con acceso a tus minions (<amount>/<max>): <#FFCC00><names>",
                Placeholder.unparsed("amount", given.size.toString()),
                Placeholder.unparsed("max", friends.max().toString()),
                Placeholder.unparsed("names", given.values.joinToString(", ")))
        }
        if (owners.isNotEmpty()) {
            access.send(player, "list-owners", "<white>Te dieron acceso: <#FFCC00><names>",
                Placeholder.unparsed("names", owners.joinToString(", ") { MyMinionsMenu.ownerName(it) }))
        }
    }

    @Subcommand("give")
    @CommandPermission("axminions.command.give")
    @Description("Give a minion to a player")
    @AutoComplete("* @minionTypes * *")
    fun give(
        sender: CommandSender,
        receiver: Player,
        minionType: MinionType,
        @Default("1") level: Int,
        @Default("1") @Range(min = 1.0, max = 64.0) amount: Int
    ) {
        val item = minionType.getItem(level)
        item.amount = amount

        receiver.inventory.addItem(item)
    }

    @Subcommand("fuel give")
    @CommandPermission("axminions.command.fuel.give")
    fun give(sender: CommandSender, id: String, receiver: Player, @Default("1") amount: Int) {
        val item = ItemBuilder.create(Config.CHARGE_ITEMS().getSection(id)).get()
        item.amount = amount
        receiver.inventory.addItem(item)
    }

    @Subcommand("fuel add")
    @CommandPermission("axminions.command.fuel.add")
    fun add(player: Player, id: String, charge: Int) {
        val item = ItemBuilder.create(player.inventory.itemInMainHand).serialize(true)
        item["charge"] = charge
        AxMinionsPlugin.config.getConfig().set("charge.items.$id", item)
        AxMinionsPlugin.config.getConfig().save()
    }

    @Subcommand("reload")
    @CommandPermission("axminions.command.reload")
    @Description("Reload the configurations of the plugin")
    fun reload(sender: CommandSender) {
        val start = System.currentTimeMillis()
        AxMinionsPlugin.config.reload()
        AxMinionsPlugin.messages.reload()

        MinionTypes.getMinionTypes().fastFor { _, v ->
            v.getConfig().reload()
        }

        AxMinionsAPI.INSTANCE.getMinions().fastFor {
            it.markDirty()
        }

        AxMinionsPlugin.integrations.reload()

        sender.sendMessage(
            StringUtils.formatToString(
                Messages.PREFIX() + Messages.RELOAD_SUCCESS(),
                Placeholder.unparsed("time", (System.currentTimeMillis() - start).toString())
            )
        )
    }

    @Subcommand("convert")
    @CommandPermission("axminions.command.convert")
    @Description("Convert from a different plugin")
    fun convert(sender: CommandSender) {
        val converter = LitMinionsConverter()
        converter.convert()
    }

    @Subcommand("stats", "statistics")
    @CommandPermission("axminions.command.statistics")
    @Description("Get statistics of plugin")
    fun stats(sender: CommandSender) {
        val minions = AxMinionsAPI.INSTANCE.getMinions()
        var loaded = 0
        val total = minions.size

        minions.fastFor {
            if (it.isTicking()) {
                loaded++
            }
        }

        sender.sendMessage(
            StringUtils.formatToString(
                Messages.STATISTICS(),
                Placeholder.unparsed("ticking", loaded.toString()),
                Placeholder.unparsed("not-ticking", (total - loaded).toString()),
                Placeholder.unparsed("total", total.toString())
            )
        )
    }

    @Subcommand("reset")
    @CommandPermission("axminions.command.reset")
    fun reset(sender: CommandSender, offlinePlayer: OfflinePlayer) {
        val minions = AxMinionsAPI.INSTANCE.getMinions()
        val ownerUUID = offlinePlayer.uniqueId
        AxMinionsPlugin.dataQueue.submit {
            minions.fastFor {
                if (it.getOwnerUUID() == ownerUUID) {
                    it.remove()
                }
            }

            sender.sendMessage(StringUtils.formatToString(Messages.PREFIX() + Messages.RESET(), Placeholder.unparsed("player", offlinePlayer.name ?: "---")))
        }
    }

    @Subcommand("extraslot")
    @CommandPermission("axminions.command.extraslot")
    fun extraSlot(commandSender: CommandSender, offlinePlayer: OfflinePlayer, amount: Int) {
        AxMinionsPlugin.dataQueue.submit {
            val original = AxMinionsPlugin.dataHandler.getExtraSlots(offlinePlayer.uniqueId)
            AxMinionsPlugin.dataHandler.addUser(offlinePlayer.uniqueId, offlinePlayer.name ?: "---")
            AxMinionsPlugin.dataHandler.addExtraSlot(offlinePlayer.uniqueId, amount)
            commandSender.sendMessage(StringUtils.formatToString(Messages.PREFIX() + Messages.SLOT_GIVE(), Placeholder.unparsed("player", offlinePlayer.name ?: "???"), Placeholder.unparsed("amount", amount.toString())))
            offlinePlayer.player?.sendMessage(StringUtils.formatToString(Messages.PREFIX() + Messages.SLOT_RECEIVE(), Placeholder.unparsed("amount", amount.toString()), Placeholder.unparsed("from", original.toString()), Placeholder.unparsed("to", (original + amount).toString())))
        }
    }
}