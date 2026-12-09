package com.artillexstudios.axminions.minions

import com.artillexstudios.axapi.scheduler.Scheduler
import com.artillexstudios.axminions.api.minions.Minion
import com.artillexstudios.axminions.api.utils.fastFor
import java.util.UUID

object MinionTicker {
    private var tick = 0L

    // Ederus: minions that are not close to each other act on different ticks (see isDue).
    @Volatile
    private var layoutVersion = 0
    private var groupedVersion = -1

    /** How far apart two minions can be and still not touch the same mob, block or item. */
    private const val MARGIN = 6.0
    private const val CELL_SHIFT = 5 // 32 blocks
    private const val OFFSET_SPAN = 1L shl 24
    private const val FALLBACK_REACH = 10.0
    /** Groups are also made again every 5 minutes (a reload that changed ranges, a world loaded later). */
    private const val REGROUP_EVERY = 6000L

    private inline fun tickAll() {
        Minions.get { minions ->
            if (groupedVersion != layoutVersion || tick % REGROUP_EVERY == 0L) {
                groupedVersion = layoutVersion
                regroup(minions)
            }

            minions.fastFor { pos ->
                if (!pos.ticking) return@fastFor
                pos.minions.fastFor {
                    it.tick()
                }
            }
        }

        tick++
    }

    fun startTicking() {
        Scheduler.get().runTimer({ _ ->
            tickAll()
        }, 1, 1)
    }

    fun getTick(): Long {
        return this.tick
    }

    /**
     * Ederus: whether this is one of the ticks the minion acts on. Same interval as before
     * (tick % nextAction == 0), moved by the offset of its group so that the minions of
     * the whole server do not all act on the same tick.
     */
    fun isDue(minion: Minion): Boolean {
        val every = minion.getNextAction().toLong()
        val offset = (minion as? com.artillexstudios.axminions.minions.Minion)?.tickOffset ?: 0L
        return (tick + offset) % every == 0L
    }

    /** Ederus: a minion was placed, removed or linked to another chest; groups are made again on the next tick. */
    fun layoutChanged() {
        layoutVersion++
    }

    /**
     * Ederus: minions whose areas could reach the same mob, block or item (or that share a chest)
     * end up in the same group and keep one offset, so among them everything happens on the same
     * ticks and in the same order as before (hits that land on the same tick, blocks, chests).
     * Only groups that cannot touch each other are moved apart.
     */
    private fun regroup(chunks: ArrayList<com.artillexstudios.axminions.api.minions.utils.ChunkPos>) {
        val all = ArrayList<com.artillexstudios.axminions.minions.Minion>()
        chunks.fastFor { pos ->
            pos.minions.fastFor {
                if (it is com.artillexstudios.axminions.minions.Minion) all.add(it)
            }
        }
        val size = all.size
        if (size == 0) return

        val parent = IntArray(size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        val reachByType = HashMap<com.artillexstudios.axminions.api.minions.miniontype.MinionType, Double>()
        val reach = DoubleArray(size)
        val worlds = arrayOfNulls<UUID>(size)
        val cells = HashMap<CellKey, MutableList<Int>>()
        val chests = HashMap<ChestKey, Int>()
        for (i in 0 until size) {
            val minion = all[i]
            val location = minion.getLocation()
            if (!location.isWorldLoaded) continue
            val world = location.world ?: continue
            worlds[i] = world.uid
            val typeReach = reachByType.getOrPut(minion.getType()) { maxRange(minion.getType()) }
            reach[i] = maxOf(typeReach, minion.getRange(), 1.0)
            cells.getOrPut(CellKey(world.uid, location.blockX shr CELL_SHIFT, location.blockZ shr CELL_SHIFT)) { ArrayList(4) }.add(i)

            val chest = minion.getLinkedChest()
            val chestWorld = if (chest != null && chest.isWorldLoaded) chest.world else null
            if (chest != null && chestWorld != null) {
                val key = ChestKey(chestWorld.uid, chest.blockX, chest.blockY, chest.blockZ)
                val other = chests.putIfAbsent(key, i)
                if (other != null) union(other, i)
            }
        }

        // Pairs that could reach the same thing. A cell is 32 blocks, more than any two ranges and the margin
        // together, so the neighbour cells are enough; if a range is ever bigger, look further.
        val maxReach = reach.maxOrNull() ?: 0.0
        val cellsAround = (((2 * maxReach + MARGIN).toInt() + 1) shr CELL_SHIFT) + 1
        for (i in 0 until size) {
            val world = worlds[i] ?: continue
            val a = all[i].getLocation()
            val cx = a.blockX shr CELL_SHIFT
            val cz = a.blockZ shr CELL_SHIFT
            for (dx in -cellsAround..cellsAround) {
                for (dz in -cellsAround..cellsAround) {
                    val list = cells[CellKey(world, cx + dx, cz + dz)] ?: continue
                    list.fastFor { j ->
                        if (j <= i) return@fastFor
                        val b = all[j].getLocation()
                        val limit = reach[i] + reach[j] + MARGIN
                        if (Math.abs(a.x - b.x) <= limit && Math.abs(a.y - b.y) <= limit && Math.abs(a.z - b.z) <= limit) {
                            union(i, j)
                        }
                    }
                }
            }
        }

        // The group keeps the offset of its oldest minion (lowest id): placing a new minion next to a
        // group does not move the ones already there.
        val leader = HashMap<Int, Int>()
        for (i in 0 until size) {
            val root = find(i)
            val current = leader[root]
            if (current == null || all[i].getLocationId() < all[current].getLocationId()) leader[root] = i
        }
        for (i in 0 until size) {
            all[i].tickOffset = offsetFor(all[leader[find(i)]!!].getLocationId())
        }
    }

    /** Spread evenly (golden ratio) so groups land on different ticks for any interval. */
    private fun offsetFor(id: Int): Long {
        val mixed = (id.toLong() * -0x61c8864680b583ebL) ushr 40
        return mixed and (OFFSET_SPAN - 1)
    }

    /** The biggest range of the type at any level (an upgrade never needs new groups); 0 if it has none. */
    private fun maxRange(type: com.artillexstudios.axminions.api.minions.miniontype.MinionType): Double {
        var max = 0.0
        try {
            type.getConfig().getSection("upgrades")?.getRoutesAsStrings(false)?.forEach {
                val level = it.toIntOrNull() ?: return@forEach
                max = maxOf(max, type.getDouble("range", level))
            }
        } catch (_: RuntimeException) {
            return FALLBACK_REACH
        }
        return max
    }

    private data class CellKey(val world: UUID, val x: Int, val z: Int)
    private data class ChestKey(val world: UUID, val x: Int, val y: Int, val z: Int)
}
