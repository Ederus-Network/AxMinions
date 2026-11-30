package com.artillexstudios.axminions.api.events

import com.artillexstudios.axminions.api.minions.Minion
import org.bukkit.Bukkit
import org.bukkit.event.HandlerList
import java.util.UUID

/**
 * Ederus: a seller minion sold something in one run. Fired once per run, after the sale (not cancellable).
 *
 * @param owner the owner of the minion (the daily limits count per owner)
 * @param sold material name -> units sold in this run
 * @param money money added to the minion storage in this run
 * @param dailyLimits material name -> units a day per owner (seller.yml daily-limits); only limited materials
 */
class MinionSellEvent(
    minion: Minion,
    val owner: UUID,
    val sold: Map<String, Long>,
    val money: Double,
    val dailyLimits: Map<String, Long>
) : MinionEvent(minion, !Bukkit.isPrimaryThread()) {
    companion object {
        private val handlerList = HandlerList()

        @JvmStatic
        fun getHandlerList(): HandlerList = handlerList
    }

    override fun getHandlers(): HandlerList {
        return handlerList
    }
}
