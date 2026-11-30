package com.artillexstudios.axminions.listeners

import com.artillexstudios.axapi.scheduler.Scheduler
import com.artillexstudios.axapi.utils.StringUtils
import com.artillexstudios.axminions.api.config.Config
import com.artillexstudios.axminions.api.config.Messages
import com.artillexstudios.axminions.api.utils.CoolDown
import com.artillexstudios.axminions.api.utils.TimeUtils
import com.artillexstudios.axminions.gui.FriendMinionsMenu
import com.artillexstudios.axminions.gui.FuelMenu
import com.artillexstudios.axminions.gui.MyMinionsMenu
import com.artillexstudios.axminions.minions.MinionAccess
import com.artillexstudios.axminions.minions.MinionFriends
import com.artillexstudios.axminions.minions.Minions
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.inventory.ItemStack
import java.util.UUID

class MyMinionsListener : Listener {
    private val coolDown = CoolDown<Player>()

    @EventHandler
    fun onInventoryDragEvent(event: InventoryDragEvent) {
        val holder = event.inventory.holder
        if (holder !is MyMinionsMenu && holder !is FriendMinionsMenu && holder !is FuelMenu) return

        event.isCancelled = true
    }

    /** InventoryClickEvent forbids opening another inventory during its transaction. */
    private fun later(player: Player, action: () -> Unit) {
        Scheduler.get().runAt(player.location) { _ ->
            if (player.isOnline) action()
        }
    }

    private fun stillFriend(player: Player, owner: UUID): Boolean {
        if (owner == player.uniqueId || MinionFriends.has(owner, player.uniqueId)) return true
        player.closeInventory()
        MinionAccess.send(player, "no-longer", "<red>Ya no tienes acceso a los minions de <owner>.",
            Placeholder.unparsed("owner", MyMinionsMenu.ownerName(owner)))
        return false
    }

    /**
     * Shares [original] (a fuel) among all the minions of [owner]. [write] gets what is left
     * (null when nothing) only if something was spent. Returns true when the menu should redraw.
     */
    private fun shareFuel(player: Player, owner: UUID, original: ItemStack, write: (ItemStack?) -> Unit): Boolean {
        if (!Config.CHARGE_ENABLED()) return false
        if (MinionAccess.fuelSeconds(original) == null) {
            MinionAccess.send(player, "not-fuel", "<red>Eso no es combustible para minions.")
            return false
        }
        val minions = MinionAccess.minionsOf(owner)
        if (minions.isEmpty()) return false
        // Work on a copy and write back what is left, so the slot always matches what was spent
        val stack = original.clone()
        val result = MinionAccess.fuelAll(stack, minions)
        if (result.used > 0) {
            write(if (stack.amount <= 0) null else stack)
            later(player) { player.updateInventory() }
        }
        if (result.used == 0) {
            MinionAccess.send(player, "fuel-full", "<#FFCC00>Todos los minions ya tienen la carga llena.")
        } else {
            MinionAccess.send(player, "fuel-done", "<#33FF33>Repartiste <used> de combustible entre <minions> minions (<time> en total).",
                Placeholder.unparsed("used", result.used.toString()),
                Placeholder.unparsed("minions", result.minions.toString()),
                Placeholder.unparsed("time", TimeUtils.format(result.seconds * 1000L)))
        }
        return true
    }

    @EventHandler
    fun onInventoryClickEvent(event: InventoryClickEvent) {
        val holder = event.inventory.holder
        if (holder is FriendMinionsMenu) {
            event.isCancelled = true
            val player = event.whoClicked as? Player ?: return
            if (event.clickedInventory != event.inventory) return
            if (coolDown.contains(player)) return
            coolDown.add(player, 250)
            if (event.slot == FriendMinionsMenu.BACK_SLOT) {
                later(player) { MyMinionsMenu(player).open() }
                return
            }
            val owner = holder.owners.getOrNull(event.slot) ?: return
            if (!stillFriend(player, owner)) return
            later(player) { MyMinionsMenu(player, 0, owner).open() }
            return
        }

        if (holder is FuelMenu) {
            event.isCancelled = true
            val player = event.whoClicked as? Player ?: return
            if (event.clickedInventory == null) return
            if (coolDown.contains(player)) return
            coolDown.add(player, 250)
            if (!stillFriend(player, holder.owner)) return
            if (event.clickedInventory == player.inventory) {
                val slot = event.slot
                val original = player.inventory.getItem(slot) ?: return
                if (shareFuel(player, holder.owner, original) { player.inventory.setItem(slot, it) }) holder.refresh()
                return
            }
            if (event.clickedInventory != event.inventory) return
            when (event.slot) {
                FuelMenu.BACK_SLOT -> { val owner = holder.owner; later(player) { MyMinionsMenu(player, 0, owner).open() } }
                FuelMenu.PREVIOUS_SLOT -> holder.changePage(-1)
                FuelMenu.NEXT_SLOT -> holder.changePage(1)
            }
            return
        }

        val menu = holder as? MyMinionsMenu ?: return
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        if (event.clickedInventory == null) return

        if (coolDown.contains(player)) return
        coolDown.add(player, 250)

        if (!stillFriend(player, menu.owner)) return

        // A fuel clicked in the player's own inventory is shared among all the minions shown
        if (event.clickedInventory == player.inventory) {
            val slot = event.slot
            val original = player.inventory.getItem(slot) ?: return
            if (shareFuel(player, menu.owner, original) { player.inventory.setItem(slot, it) }) menu.refresh()
            return
        }

        if (event.clickedInventory != event.inventory) return

        when (event.slot) {
            MyMinionsMenu.PREVIOUS_SLOT -> {
                if (menu.page() > 0) menu.changePage(-1)
                else if (!menu.own) later(player) { FriendMinionsMenu(player).open() }
                return
            }

            MyMinionsMenu.NEXT_SLOT -> {
                menu.changePage(1)
                return
            }

            MyMinionsMenu.FRIENDS_SLOT -> {
                if (menu.own) later(player) { FriendMinionsMenu(player).open() }
                return
            }

            MyMinionsMenu.COLLECT_SLOT -> {
                var total = 0.0
                var sellers = 0
                for (minion in MinionAccess.minionsOf(menu.owner)) {
                    val paid = MinionAccess.collect(player, minion)
                    if (paid > 0) {
                        total += paid
                        sellers++
                    }
                }
                if (sellers == 0) {
                    MinionAccess.send(player, "collect-empty", "<#FFCC00>Los vendedores no tienen dinero guardado.")
                } else if (!menu.own && MinionFriends.moneyToOwner()) {
                    MinionAccess.send(player, "collect-done-owner", "<#33FF33>Recolectaste <#FFCC00>$<amount></#FFCC00> de <sellers> vendedores para <owner>.",
                        Placeholder.unparsed("amount", MinionAccess.money(total)),
                        Placeholder.unparsed("sellers", sellers.toString()),
                        Placeholder.unparsed("owner", MyMinionsMenu.ownerName(menu.owner)))
                } else {
                    MinionAccess.send(player, "collect-done", "<#33FF33>Recolectaste <#FFCC00>$<amount></#FFCC00> de <sellers> vendedores.",
                        Placeholder.unparsed("amount", MinionAccess.money(total)),
                        Placeholder.unparsed("sellers", sellers.toString()))
                }
                menu.refresh()
                return
            }

            MyMinionsMenu.FUEL_SLOT -> {
                if (!Config.CHARGE_ENABLED()) return
                // Fuel in hand (on the cursor): share it as before. Empty hand: see the fuel of each one
                val cursor = event.cursor
                if (cursor != null && !cursor.type.isAir) {
                    if (shareFuel(player, menu.owner, cursor) { left -> later(player) { player.setItemOnCursor(left); player.updateInventory() } }) menu.refresh()
                    return
                }
                val owner = menu.owner
                later(player) { FuelMenu(player, 0, owner).open() }
                return
            }
        }

        val minion = menu.minionAt(event.slot) ?: return

        // It may have been picked up or changed hands while the menu was open
        if (minion.getOwnerUUID() != menu.owner || !Minions.getMinions().contains(minion)) {
            player.sendMessage(StringUtils.formatToString(Messages.PREFIX() + MyMinionsMenu.message("gone", "<red>Ese minion ya no está colocado.")))
            menu.refresh()
            return
        }

        // Same as right clicking it in the world: its own GUI. A friend sees it too,
        // but MinionInventoryListener only lets them collect and add fuel.
        minion.openInventory(player)
    }
}
