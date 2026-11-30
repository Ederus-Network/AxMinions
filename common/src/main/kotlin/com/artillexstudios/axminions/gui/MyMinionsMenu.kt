package com.artillexstudios.axminions.gui

import com.artillexstudios.axapi.utils.ItemBuilder
import com.artillexstudios.axapi.utils.StringUtils
import com.artillexstudios.axminions.api.AxMinionsAPI
import com.artillexstudios.axminions.api.config.Config
import com.artillexstudios.axminions.api.config.Messages
import com.artillexstudios.axminions.api.minions.Minion
import com.artillexstudios.axminions.api.utils.TimeUtils
import com.artillexstudios.axminions.api.warnings.Warnings
import com.artillexstudios.axminions.minions.MinionAccess
import com.artillexstudios.axminions.minions.MinionFriends
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SkullMeta
import java.util.UUID

/**
 * /minions list: every minion of [owner] (the player, or a friend that gave access).
 * Clicking one opens its own GUI. The bottom row collects what all the sellers sold and
 * shares fuel among all of them (click a fuel in your inventory). Texts live in messages.yml
 * under "my-minions" and every key has a default here, so old files keep working.
 */
class MyMinionsMenu(private val player: Player, private var page: Int = 0, val owner: UUID = player.uniqueId) : InventoryHolder {
    companion object {
        const val SIZE = 54
        const val PER_PAGE = 45
        const val PREVIOUS_SLOT = 45
        const val FRIENDS_SLOT = 46
        const val COLLECT_SLOT = 47
        const val INFO_SLOT = 49
        const val FUEL_SLOT = 51
        const val NEXT_SLOT = 53

        private val DEFAULT_LORE = listOf(
            "",
            " <gray>- <white>Mundo: <#FFCC00><world>",
            " <gray>- <white>Posición: <#FFCC00><x>, <y>, <z>",
            " <gray>- <white>Carga: <#FFCC00><charge>",
            "<status>",
            "",
            "<#FB8E08><b>(!)</b> Clic para abrir su menú"
        )

        private val DEFAULT_LORE_NO_CHARGE = listOf(
            "",
            " <gray>- <white>Mundo: <#FFCC00><world>",
            " <gray>- <white>Posición: <#FFCC00><x>, <y>, <z>",
            "<status>",
            "",
            "<#FB8E08><b>(!)</b> Clic para abrir su menú"
        )

        fun message(route: String, default: String): String {
            return AxMinionsAPI.INSTANCE.getMessages().get("my-minions.$route", default)
        }

        fun messageList(route: String, default: List<String>): List<String> {
            return AxMinionsAPI.INSTANCE.getMessages().get("my-minions.$route", default)
        }

        fun ownedMinions(player: Player): List<Minion> = MinionAccess.minionsOf(player.uniqueId)

        fun ownerName(owner: UUID): String {
            val saved = MinionFriends.ownerName(owner)
            if (saved.isNotEmpty()) return saved
            return Bukkit.getOfflinePlayer(owner).name ?: "???"
        }

        fun head(owner: UUID): ItemStack {
            val item = ItemStack(Material.PLAYER_HEAD)
            val meta = item.itemMeta as? SkullMeta ?: return item
            meta.owningPlayer = Bukkit.getOfflinePlayer(owner)
            item.itemMeta = meta
            return item
        }
    }

    private val inventory: Inventory
    private var minions: List<Minion> = emptyList()
    val own: Boolean get() = owner == player.uniqueId

    init {
        minions = MinionAccess.minionsOf(owner)
        page = page.coerceIn(0, pages() - 1)
        inventory = Bukkit.createInventory(this, SIZE, title())
    }

    override fun getInventory(): Inventory {
        return inventory
    }

    fun pages(): Int {
        return maxOf(1, (minions.size + PER_PAGE - 1) / PER_PAGE)
    }

    fun page(): Int = page

    fun minions(): List<Minion> = minions

    private fun title(): String {
        val pageResolvers = arrayOf<TagResolver>(
            Placeholder.unparsed("page", (page + 1).toString()),
            Placeholder.unparsed("pages", pages().toString()),
            Placeholder.unparsed("owner", ownerName(owner))
        )
        return if (own) {
            StringUtils.formatToString(message("title", "<#00AAFF>Mis minions <gray>(<page>/<pages>)"), *pageResolvers)
        } else {
            StringUtils.formatToString(message("title-friend", "<#00AAFF>Minions de <owner> <gray>(<page>/<pages>)"), *pageResolvers)
        }
    }

    fun open() {
        render()
        player.openInventory(inventory)
    }

    fun changePage(delta: Int) {
        val target = page + delta
        if (target < 0 || target >= pages()) return
        // The title shows the page, so a new page needs a new inventory
        MyMinionsMenu(player, target, owner).open()
    }

    /** Minion shown in [slot] of the current page, or null. */
    fun minionAt(slot: Int): Minion? {
        if (slot < 0 || slot >= PER_PAGE) return null
        return minions.getOrNull(page * PER_PAGE + slot)
    }

    /** Re-reads the minions and redraws the current page. */
    fun refresh() {
        minions = MinionAccess.minionsOf(owner)
        if (page >= pages()) page = pages() - 1
        render()
    }

    private fun render() {
        inventory.clear()
        val filler = ItemBuilder.create(AxMinionsAPI.INSTANCE.getConfig().getConfig().getSection("gui.items.filler")).get()
        for (slot in PER_PAGE until SIZE) {
            inventory.setItem(slot, filler)
        }

        val start = page * PER_PAGE
        for (i in 0 until PER_PAGE) {
            val minion = minions.getOrNull(start + i) ?: break
            inventory.setItem(i, entry(minion))
        }

        if (page > 0) {
            inventory.setItem(PREVIOUS_SLOT, ItemBuilder.create(Material.ARROW)
                .setName(message("previous", "<#FFCC00><b>«</b> Página anterior"))
                .get())
        } else if (!own) {
            inventory.setItem(PREVIOUS_SLOT, ItemBuilder.create(Material.ARROW)
                .setName(message("back-friends", "<#FFCC00><b>«</b> Volver a tus amigos"))
                .get())
        }

        if (page < pages() - 1) {
            inventory.setItem(NEXT_SLOT, ItemBuilder.create(Material.ARROW)
                .setName(message("next", "<#FFCC00>Página siguiente <b>»</b>"))
                .get())
        }

        if (own) {
            val friendsCount = Placeholder.unparsed("amount", MinionFriends.ownersFor(player.uniqueId).size.toString())
            inventory.setItem(FRIENDS_SLOT, ItemBuilder.create(head(player.uniqueId))
                .setName(message("friends-button.name", "<#00AAFF><b>Minions de amigos"), friendsCount)
                .setLore(messageList("friends-button.lore", listOf(
                    "",
                    " <gray>- <white>Te dieron acceso: <#FFCC00><amount>",
                    "",
                    "<gray>Puedes recolectar lo vendido y",
                    "<gray>ponerles combustible.",
                    "",
                    "<#FB8E08><b>(!)</b> Clic para verlos"
                )), friendsCount)
                .get())
        }

        val sellers = minions.filter { MinionAccess.isSeller(it) }
        val stored = sellers.sumOf { it.getStorage() }
        val collectResolvers = arrayOf<TagResolver>(
            Placeholder.unparsed("sellers", sellers.size.toString()),
            Placeholder.unparsed("amount", MinionAccess.money(stored))
        )
        inventory.setItem(COLLECT_SLOT, ItemBuilder.create(Material.GOLD_INGOT)
            .setName(message("collect-all.name", "<#33FF33><b>Recolectar lo vendido"), *collectResolvers)
            .setLore(messageList("collect-all.lore", listOf(
                "",
                " <gray>- <white>Vendedores: <#FFCC00><sellers>",
                " <gray>- <white>Dinero guardado: <#33FF33>$<amount>",
                "",
                "<#FB8E08><b>(!)</b> Clic para recolectarlo todo"
            )), *collectResolvers)
            .get())

        if (Config.CHARGE_ENABLED()) {
            val now = System.currentTimeMillis()
            val empty = minions.count { it.getCharge() < now }
            val fuelResolvers = arrayOf<TagResolver>(
                Placeholder.unparsed("minions", minions.size.toString()),
                Placeholder.unparsed("empty", empty.toString()),
                Placeholder.unparsed("max", TimeUtils.format(Config.MAX_CHARGE() * 60L * 1000L))
            )
            inventory.setItem(FUEL_SLOT, ItemBuilder.create(Material.BLAZE_POWDER)
                .setName(message("fuel-all.name", "<#FB8E08><b>Combustible para todos"), *fuelResolvers)
                .setLore(messageList("fuel-all.lore", listOf(
                    "",
                    " <gray>- <white>Minions: <#FFCC00><minions>",
                    " <gray>- <white>Sin carga: <#FF3333><empty>",
                    " <gray>- <white>Carga máxima: <#FFCC00><max>",
                    "",
                    "<gray>Haz clic en un combustible de tu",
                    "<gray>inventario: se reparte por igual",
                    "<gray>entre todos y solo se gasta lo necesario.",
                    "",
                    "<#FB8E08><b>(!)</b> Clic para ver el combustible de cada uno"
                )), *fuelResolvers)
                .get())
        }

        inventory.setItem(INFO_SLOT, if (own) yourFriendsItem() else ownerInfoItem())
    }

    private fun yourFriendsItem(): ItemStack {
        val given = MinionFriends.friendsOf(player.uniqueId)
        val resolvers = arrayOf<TagResolver>(
            Placeholder.unparsed("amount", minions.size.toString()),
            Placeholder.unparsed("friends", given.size.toString()),
            Placeholder.unparsed("max", MinionFriends.max().toString()),
            Placeholder.unparsed("add_command", "/minions add <jugador>"),
            Placeholder.unparsed("remove_command", "/minions remove <jugador>")
        )
        val lore = messageList("info.lore", listOf(
            "",
            " <gray>- <white>Colocados: <#FFCC00><amount>",
            " <gray>- <white>Amigos con acceso: <#FFCC00><friends>/<max>",
            "<friend_list>",
            "",
            "<gray>Agregar: <white><add_command>",
            "<gray>Quitar: <white><remove_command>",
            "",
            "<gray>Tus amigos pueden recolectar lo vendido",
            "<gray>y poner combustible, nada más."
        )).flatMap { line ->
            if (line.trim() == "<friend_list>") given.values.map { message("info.friend-line", "   <gray>▪ <white><friend>").replace("<friend>", it.replace("<", "")) }
            else listOf(line)
        }
        return ItemBuilder.create(Material.BOOK)
            .setName(message("info.name", "<#00AAFF><b>Tus minions"), *resolvers)
            .setLore(lore, *resolvers)
            .get()
    }

    private fun ownerInfoItem(): ItemStack {
        val resolvers = arrayOf<TagResolver>(
            Placeholder.unparsed("owner", ownerName(owner)),
            Placeholder.unparsed("amount", minions.size.toString())
        )
        return ItemBuilder.create(head(owner))
            .setName(message("friend-info.name", "<#00AAFF><b>Minions de <owner>"), *resolvers)
            .setLore(messageList("friend-info.lore", listOf(
                "",
                " <gray>- <white>Colocados: <#FFCC00><amount>",
                "",
                "<gray>Puedes recolectar lo vendido y",
                "<gray>ponerles combustible, nada más."
            )), *resolvers)
            .get()
    }

    private fun entry(minion: Minion): ItemStack {
        val location = minion.getLocation()
        val level = minion.getLevel()
        val now = System.currentTimeMillis()
        val chargeEnabled = Config.CHARGE_ENABLED()
        val outOfCharge = chargeEnabled && minion.getCharge() < now
        val warning = minion.getWarning()

        val status = when {
            outOfCharge -> message("status.no-charge", " <gray>- <white>Estado: <#FF3333>Sin carga")
            warning != null && warning != Warnings.NO_CHARGE -> message("status.warning", " <gray>- <white>Aviso: <warning>")
            !minion.isTicking() -> message("status.unloaded", " <gray>- <white>Estado: <gray>En pausa (zona sin cargar)")
            else -> message("status.working", " <gray>- <white>Estado: <#33FF33>Trabajando")
        }

        val template = if (chargeEnabled) {
            messageList("entry.lore", DEFAULT_LORE)
        } else {
            messageList("entry.lore-no-charge", DEFAULT_LORE_NO_CHARGE)
        }

        val lore = mutableListOf<String>()
        for (line in template) {
            if (line.trim() == "<status>") {
                if (status.isNotBlank()) lore.add(status)
            } else {
                lore.add(line)
            }
        }

        val typeName = minion.getType().getConfig().get("name", minion.getType().getName())
        val resolvers = arrayOf<TagResolver>(
            Placeholder.parsed("type", typeName),
            Placeholder.parsed("level_color", Messages.LEVEL_COLOR(level)),
            Placeholder.unparsed("level", level.toString()),
            Placeholder.unparsed("world", location.world?.name ?: "---"),
            Placeholder.unparsed("x", location.blockX.toString()),
            Placeholder.unparsed("y", location.blockY.toString()),
            Placeholder.unparsed("z", location.blockZ.toString()),
            Placeholder.unparsed("charge", TimeUtils.format(minion.getCharge() - now)),
            Placeholder.parsed("warning", warning?.getContent() ?: "")
        )

        return ItemBuilder.create(minion.getType().getItem(level))
            .setName(message("entry.name", "<type> <gray>(Nivel <level_color><level><gray>)"), *resolvers)
            .setLore(lore, *resolvers)
            .get()
    }
}

/** Heads of the players that gave this player access to their minions. */
class FriendMinionsMenu(private val player: Player) : InventoryHolder {
    companion object {
        const val SIZE = 54
        const val BACK_SLOT = 45
    }

    private val inventory: Inventory = Bukkit.createInventory(this, SIZE,
        StringUtils.formatToString(MyMinionsMenu.message("friends-menu.title", "<#00AAFF>Minions de amigos")))
    var owners: List<UUID> = emptyList()
        private set

    override fun getInventory(): Inventory = inventory

    fun open() {
        owners = MinionFriends.ownersFor(player.uniqueId).take(45)
        val filler = ItemBuilder.create(AxMinionsAPI.INSTANCE.getConfig().getConfig().getSection("gui.items.filler")).get()
        for (slot in 45 until SIZE) inventory.setItem(slot, filler)
        val counts = HashMap<UUID, Int>()
        for (minion in com.artillexstudios.axminions.minions.Minions.getMinions()) {
            if (minion.getOwnerUUID() in owners) counts.merge(minion.getOwnerUUID(), 1, Int::plus)
        }
        owners.forEachIndexed { i, owner ->
            val resolvers = arrayOf<TagResolver>(
                Placeholder.unparsed("owner", MyMinionsMenu.ownerName(owner)),
                Placeholder.unparsed("amount", (counts[owner] ?: 0).toString())
            )
            inventory.setItem(i, ItemBuilder.create(MyMinionsMenu.head(owner))
                .setName(MyMinionsMenu.message("friends-menu.entry.name", "<#00AAFF><b><owner>"), *resolvers)
                .setLore(MyMinionsMenu.messageList("friends-menu.entry.lore", listOf(
                    "",
                    " <gray>- <white>Minions: <#FFCC00><amount>",
                    "",
                    "<#FB8E08><b>(!)</b> Clic para ver sus minions"
                )), *resolvers)
                .get())
        }
        if (owners.isEmpty()) {
            val me = Placeholder.unparsed("command", "/minions add ${player.name}")
            inventory.setItem(22, ItemBuilder.create(Material.PAPER)
                .setName(MyMinionsMenu.message("friends-menu.empty.name", "<gray><b>Nadie te dio acceso"), me)
                .setLore(MyMinionsMenu.messageList("friends-menu.empty.lore", listOf(
                    "",
                    "<gray>Para darte acceso, tu amigo usa:",
                    "<white><command>"
                )), me)
                .get())
        }
        inventory.setItem(BACK_SLOT, ItemBuilder.create(Material.ARROW)
            .setName(MyMinionsMenu.message("back-own", "<#FFCC00><b>«</b> Volver a tus minions"))
            .get())
        player.openInventory(inventory)
    }
}
