package com.artillexstudios.axminions.gui

import com.artillexstudios.axapi.utils.ItemBuilder
import com.artillexstudios.axapi.utils.StringUtils
import com.artillexstudios.axminions.api.AxMinionsAPI
import com.artillexstudios.axminions.api.config.Config
import com.artillexstudios.axminions.api.config.Messages
import com.artillexstudios.axminions.api.minions.Minion
import com.artillexstudios.axminions.api.utils.TimeUtils
import com.artillexstudios.axminions.minions.MinionAccess
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import java.util.UUID

/**
 * Ederus: the fuel left in every minion of [owner], the ones that run out first at the top.
 * Opened from the "Combustible para todos" button of /minions list. Read only: clicking a
 * fuel of your inventory still shares it among all of them. Texts under "my-minions.fuel-menu".
 */
class FuelMenu(private val player: Player, private var page: Int = 0, val owner: UUID = player.uniqueId) : InventoryHolder {
    companion object {
        const val SIZE = 54
        const val PER_PAGE = 45
        const val BACK_SLOT = 45
        const val PREVIOUS_SLOT = 48
        const val TOTAL_SLOT = 49
        const val NEXT_SLOT = 50
        private const val BAR = 20

        fun message(route: String, default: String): String = MyMinionsMenu.message("fuel-menu.$route", default)
        fun messageList(route: String, default: List<String>): List<String> = MyMinionsMenu.messageList("fuel-menu.$route", default)
    }

    private val inventory: Inventory
    private var minions: List<Minion> = emptyList()
    val own: Boolean get() = owner == player.uniqueId

    init {
        minions = sorted()
        page = page.coerceIn(0, pages() - 1)
        val resolvers = arrayOf<TagResolver>(
            Placeholder.unparsed("owner", MyMinionsMenu.ownerName(owner)),
            Placeholder.unparsed("page", (page + 1).toString()),
            Placeholder.unparsed("pages", pages().toString())
        )
        val title = if (own) message("title", "<#FB8E08>Combustible de tus minions <gray>(<page>/<pages>)")
            else message("title-friend", "<#FB8E08>Combustible de <owner> <gray>(<page>/<pages>)")
        inventory = Bukkit.createInventory(this, SIZE, StringUtils.formatToString(title, *resolvers))
    }

    override fun getInventory(): Inventory = inventory

    private fun sorted(): List<Minion> = MinionAccess.minionsOf(owner).sortedBy { it.getCharge() }

    fun pages(): Int = maxOf(1, (minions.size + PER_PAGE - 1) / PER_PAGE)

    fun page(): Int = page

    fun open() {
        render()
        player.openInventory(inventory)
    }

    fun changePage(delta: Int) {
        val target = page + delta
        if (target < 0 || target >= pages()) return
        FuelMenu(player, target, owner).open()
    }

    fun refresh() {
        minions = sorted()
        if (page >= pages()) page = pages() - 1
        render()
    }

    private fun bar(left: Long, max: Long): String {
        val filled = if (max <= 0) 0 else ((left * BAR + max - 1) / max).toInt().coerceIn(0, BAR)
        val color = when {
            left <= 0 -> "<#FF3333>"
            left < max / 4 -> "<#FFCC00>"
            else -> "<#33FF33>"
        }
        return color + "|".repeat(filled) + "<dark_gray>" + "|".repeat(BAR - filled)
    }

    private fun render() {
        inventory.clear()
        val filler = ItemBuilder.create(AxMinionsAPI.INSTANCE.getConfig().getConfig().getSection("gui.items.filler")).get()
        for (slot in PER_PAGE until SIZE) inventory.setItem(slot, filler)

        val now = System.currentTimeMillis()
        val max = Config.MAX_CHARGE() * 60L * 1000L

        val start = page * PER_PAGE
        for (i in 0 until PER_PAGE) {
            val minion = minions.getOrNull(start + i) ?: break
            val left = maxOf(0L, minion.getCharge() - now)
            val location = minion.getLocation()
            val level = minion.getLevel()
            val percent = if (max <= 0) 0 else (left * 100 / max).toInt().coerceIn(0, 100)
            val resolvers = arrayOf<TagResolver>(
                Placeholder.parsed("type", minion.getType().getConfig().get("name", minion.getType().getName())),
                Placeholder.parsed("level_color", Messages.LEVEL_COLOR(level)),
                Placeholder.unparsed("level", level.toString()),
                Placeholder.unparsed("world", location.world?.name ?: "---"),
                Placeholder.unparsed("x", location.blockX.toString()),
                Placeholder.unparsed("y", location.blockY.toString()),
                Placeholder.unparsed("z", location.blockZ.toString()),
                Placeholder.unparsed("left", if (left <= 0) message("empty", "Sin carga") else TimeUtils.format(left)),
                Placeholder.unparsed("percent", percent.toString()),
                Placeholder.parsed("bar", bar(left, max)),
                Placeholder.parsed("left_color", if (left <= 0) "<#FF3333>" else if (left < max / 4) "<#FFCC00>" else "<#33FF33>")
            )
            inventory.setItem(i, ItemBuilder.create(minion.getType().getItem(level))
                .setName(message("entry.name", "<type> <gray>(Nivel <level_color><level><gray>)"), *resolvers)
                .setLore(messageList("entry.lore", listOf(
                    "",
                    " <gray>- <white>Combustible: <left_color><left>",
                    " <bar> <gray><percent>%",
                    "",
                    " <gray>- <white>Mundo: <#FFCC00><world>",
                    " <gray>- <white>Posición: <#FFCC00><x>, <y>, <z>"
                )), *resolvers)
                .get())
        }

        val lefts = minions.map { maxOf(0L, it.getCharge() - now) }
        val charged = lefts.filter { it > 0 }
        val totalResolvers = arrayOf<TagResolver>(
            Placeholder.unparsed("minions", minions.size.toString()),
            Placeholder.unparsed("charged", charged.size.toString()),
            Placeholder.unparsed("empty", (minions.size - charged.size).toString()),
            Placeholder.unparsed("total", if (lefts.sum() <= 0) message("empty", "Sin carga") else TimeUtils.format(lefts.sum())),
            Placeholder.unparsed("first", if (charged.isEmpty()) "---" else TimeUtils.format(charged.min())),
            Placeholder.unparsed("max", TimeUtils.format(max))
        )
        inventory.setItem(TOTAL_SLOT, ItemBuilder.create(Material.BLAZE_POWDER)
            .setName(message("total.name", "<#FB8E08><b>Combustible cargado"), *totalResolvers)
            .setLore(messageList("total.lore", listOf(
                "",
                " <gray>- <white>Minions: <#FFCC00><minions>",
                " <gray>- <white>Con carga: <#33FF33><charged>",
                " <gray>- <white>Sin carga: <#FF3333><empty>",
                " <gray>- <white>Total cargado: <#FFCC00><total>",
                " <gray>- <white>El primero se acaba en: <#FFCC00><first>",
                " <gray>- <white>Carga máxima de cada uno: <#FFCC00><max>",
                "",
                "<gray>Haz clic en un combustible de tu",
                "<gray>inventario para repartirlo entre todos."
            )), *totalResolvers)
            .get())

        inventory.setItem(BACK_SLOT, ItemBuilder.create(Material.ARROW)
            .setName(message("back", "<#FFCC00><b>«</b> Volver a la lista"))
            .get())
        if (page > 0) {
            inventory.setItem(PREVIOUS_SLOT, ItemBuilder.create(Material.ARROW)
                .setName(MyMinionsMenu.message("previous", "<#FFCC00><b>«</b> Página anterior"))
                .get())
        }
        if (page < pages() - 1) {
            inventory.setItem(NEXT_SLOT, ItemBuilder.create(Material.ARROW)
                .setName(MyMinionsMenu.message("next", "<#FFCC00>Página siguiente <b>»</b>"))
                .get())
        }
    }
}
