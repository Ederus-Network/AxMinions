package com.artillexstudios.axminions.minions

import com.artillexstudios.axminions.api.AxMinionsAPI
import org.bukkit.configuration.InvalidConfigurationException
import org.bukkit.configuration.file.YamlConfiguration
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.UUID

/**
 * Ederus: players an owner lets help with their minions (/minions add <player>).
 * A friend can only collect what the sellers sold and add fuel; nothing else.
 * Same shape as /misspawners of SmartSpawner: owner -> friend -> last known name, in friends.yml.
 */
object MinionFriends {
    enum class Result { ADDED, ALREADY, SELF, FULL, REMOVED, MISSING }

    private var path: Path? = null
    private val granted = HashMap<UUID, LinkedHashMap<UUID, String>>()
    private val ownerNames = HashMap<UUID, String>()

    fun max(): Int = maxOf(1, AxMinionsAPI.INSTANCE.getConfig().get("friends.max", 10))

    /** True when the money a friend collects goes to the owner instead of the friend. */
    fun moneyToOwner(): Boolean = AxMinionsAPI.INSTANCE.getConfig().get("friends.money-to-owner", false)

    @Synchronized
    fun load(file: Path) {
        path = file
        granted.clear()
        ownerNames.clear()
        if (!Files.exists(file)) return
        val yaml = YamlConfiguration()
        try {
            yaml.loadFromString(Files.readString(file))
        } catch (e: InvalidConfigurationException) {
            // A broken list must not take the plugin down. It is kept aside and nobody gets access.
            Files.move(file, file.resolveSibling(file.fileName.toString() + ".broken-" + System.currentTimeMillis()))
            return
        }
        val owners = yaml.getConfigurationSection("owners") ?: return
        for (key in owners.getKeys(false)) {
            val owner = uuid(key) ?: continue
            ownerNames[owner] = owners.getString("$key.name", "") ?: ""
            val list = owners.getConfigurationSection("$key.friends") ?: continue
            val friends = LinkedHashMap<UUID, String>()
            for (f in list.getKeys(false)) {
                val friend = uuid(f) ?: continue
                if (friend != owner) friends[friend] = list.getString(f, "") ?: ""
            }
            if (friends.isNotEmpty()) granted[owner] = friends
        }
    }

    private fun uuid(raw: String): UUID? = try {
        UUID.fromString(raw)
    } catch (e: IllegalArgumentException) {
        null
    }

    @Synchronized
    fun has(owner: UUID, player: UUID): Boolean = granted[owner]?.containsKey(player) == true

    @Synchronized
    fun add(owner: UUID, ownerName: String, friend: UUID, friendName: String): Result {
        if (owner == friend) return Result.SELF
        val friends = granted.getOrPut(owner) { LinkedHashMap() }
        val already = friends.containsKey(friend)
        if (!already && friends.size >= max()) {
            if (friends.isEmpty()) granted.remove(owner)
            return Result.FULL
        }
        val previous = friends.put(friend, friendName)
        val previousOwner = ownerNames.put(owner, ownerName)
        try {
            save()
        } catch (e: IllegalStateException) {
            if (already && previous != null) friends[friend] = previous else friends.remove(friend)
            if (friends.isEmpty()) granted.remove(owner)
            if (previousOwner == null) ownerNames.remove(owner) else ownerNames[owner] = previousOwner
            throw e
        }
        return if (already) Result.ALREADY else Result.ADDED
    }

    @Synchronized
    fun remove(owner: UUID, friend: UUID): Result {
        val friends = granted[owner]
        if (friends == null || !friends.containsKey(friend)) return Result.MISSING
        val name = friends.remove(friend) ?: ""
        if (friends.isEmpty()) granted.remove(owner)
        try {
            save()
        } catch (e: IllegalStateException) {
            granted.getOrPut(owner) { LinkedHashMap() }[friend] = name
            throw e
        }
        return Result.REMOVED
    }

    /** Friends this owner gave access to, with their last known names. */
    @Synchronized
    fun friendsOf(owner: UUID): Map<UUID, String> = LinkedHashMap(granted[owner] ?: emptyMap())

    /** Owners that gave this player access, sorted by name. */
    @Synchronized
    fun ownersFor(player: UUID): List<UUID> {
        return granted.entries.filter { it.value.containsKey(player) }.map { it.key }
            .sortedWith(compareBy<UUID>({ (ownerNames[it] ?: "").lowercase(Locale.ROOT) }, { it.toString() }))
    }

    @Synchronized
    fun ownerName(owner: UUID): String = ownerNames[owner] ?: ""

    private fun save() {
        val file = path ?: throw IllegalStateException("La lista de amigos no esta cargada")
        val yaml = YamlConfiguration()
        for ((owner, friends) in granted) {
            val key = "owners.$owner"
            yaml.set("$key.name", ownerNames[owner] ?: "")
            for ((friend, name) in friends) yaml.set("$key.friends.$friend", name)
        }
        try {
            Files.createDirectories(file.toAbsolutePath().parent)
            val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
            Files.writeString(tmp, yaml.saveToString())
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            throw IllegalStateException("No se pudo guardar la lista de amigos", e)
        }
    }
}
