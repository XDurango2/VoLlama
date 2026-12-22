package com.XDurango.VoLlama.Nearby

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Una lista de teléfonos guardada por su id permanente. */
class RememberedPeers(context: Context, prefsName: String = "remembered_peers") {

    data class Peer(val id: String, val name: String)

    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private val _peers = MutableStateFlow(load())
    val peers: StateFlow<List<Peer>> = _peers.asStateFlow()

    fun contains(id: String): Boolean = _peers.value.any { it.id == id }

    fun remember(id: String, name: String) {
        if (id.isEmpty()) return
        save(_peers.value.filterNot { it.id == id } + Peer(id, name))
    }

    fun forget(id: String) {
        save(_peers.value.filterNot { it.id == id })
    }

    private fun load(): List<Peer> {
        val json = JSONObject(prefs.getString(KEY, "{}") ?: "{}")
        return json.keys().asSequence().map { Peer(it, json.getString(it)) }.sortedBy { it.name }.toList()
    }

    private fun save(peers: List<Peer>) {
        val json = JSONObject()
        peers.forEach { json.put(it.id, it.name) }
        prefs.edit().putString(KEY, json.toString()).apply()
        _peers.value = peers.sortedBy { it.name }
    }

    private companion object {
        const val KEY = "peers"
    }
}
