package com.multiroute.data

import org.json.JSONObject

internal object TrafficHistoryCodec {
    private const val VERSION = 2

    fun encode(state: TrafficHistoryState): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("lastBootCount", state.lastBootCount)
        root.put("lastRecordedAtMs", state.lastRecordedAtMs)

        val procObj = JSONObject()
        state.lastProcCounters.forEach { (iface, v) ->
            procObj.put(iface, JSONObject().put("rx", v.rxBytes).put("tx", v.txBytes))
        }
        root.put("lastProcCounters", procObj)

        val ifaceKeyObj = JSONObject()
        state.ifaceToChannelKey.forEach { (iface, key) -> ifaceKeyObj.put(iface, key) }
        root.put("ifaceToChannelKey", ifaceKeyObj)

        val chMetaObj = JSONObject()
        state.channelMeta.forEach { (key, m) ->
            chMetaObj.put(
                key,
                JSONObject()
                    .put("iface", m.interfaceName)
                    .put("label", m.label)
                    .put("type", m.transportType)
            )
        }
        root.put("channelMeta", chMetaObj)

        val chDailyObj = JSONObject()
        state.channelDaily.forEach { (date, map) ->
            val dObj = JSONObject()
            map.forEach { (key, v) ->
                dObj.put(key, JSONObject().put("rx", v.rxBytes).put("tx", v.txBytes))
            }
            chDailyObj.put(date, dObj)
        }
        root.put("channelDaily", chDailyObj)

        val chHourlyObj = JSONObject()
        state.channelHourly.forEach { (hour, map) ->
            val hObj = JSONObject()
            map.forEach { (key, v) ->
                hObj.put(key, JSONObject().put("rx", v.rxBytes).put("tx", v.txBytes))
            }
            chHourlyObj.put(hour, hObj)
        }
        root.put("channelHourly", chHourlyObj)

        val lastAppObj = JSONObject()
        state.lastAppCounters.forEach { (key, v) ->
            lastAppObj.put(
                key,
                JSONObject()
                    .put("b", v.bytes)
                    .put("p", v.packets)
                    .put("rb", v.rxBytes)
                    .put("tb", v.txBytes)
                    .put("rp", v.rxPackets)
                    .put("tp", v.txPackets)
            )
        }
        root.put("lastAppCounters", lastAppObj)

        val appMetaObj = JSONObject()
        state.appMeta.forEach { (key, m) ->
            appMetaObj.put(key, JSONObject().put("uid", m.uid).put("label", m.label))
        }
        root.put("appMeta", appMetaObj)

        val appDailyObj = JSONObject()
        state.appDaily.forEach { (date, appsMap) ->
            val dObj = JSONObject()
            appsMap.forEach { (appKey, ifacesMap) ->
                val aObj = JSONObject()
                ifacesMap.forEach { (iface, v) ->
                    aObj.put(
                        iface,
                        JSONObject()
                            .put("b", v.bytes)
                            .put("p", v.packets)
                            .put("rb", v.rxBytes)
                            .put("tb", v.txBytes)
                            .put("rp", v.rxPackets)
                            .put("tp", v.txPackets)
                    )
                }
                dObj.put(appKey, aObj)
            }
            appDailyObj.put(date, dObj)
        }
        root.put("appDaily", appDailyObj)
        return root.toString()
    }

    fun decode(raw: String?, strict: Boolean = false): TrafficHistoryState {
        val state = TrafficHistoryState()
        if (strict) require(!raw.isNullOrBlank())
        if (raw.isNullOrBlank()) return state
        return try {
            val root = JSONObject(raw)
            state.lastBootCount = root.optInt("lastBootCount", -1)
            state.lastRecordedAtMs = root.optLong("lastRecordedAtMs", 0L)

            root.optJSONObject("lastProcCounters")?.let { obj ->
                obj.keys().forEach { iface ->
                    val v = obj.optJSONObject(iface) ?: return@forEach
                    state.lastProcCounters[iface] = ChannelByteTotal(
                        v.optLong("rx", 0L).coerceAtLeast(0L),
                        v.optLong("tx", 0L).coerceAtLeast(0L)
                    )
                }
            }
            root.optJSONObject("ifaceToChannelKey")?.let { obj ->
                obj.keys().forEach { iface ->
                    val key = obj.optString(iface)
                    if (key.isNotBlank()) state.ifaceToChannelKey[iface] = key
                }
            }
            root.optJSONObject("channelMeta")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optJSONObject(key) ?: return@forEach
                    state.channelMeta[key] = ChannelTrafficMeta(
                        key = key,
                        interfaceName = v.optString("iface", key),
                        label = v.optString("label", key),
                        transportType = v.optString("type", "other")
                    )
                }
            }
            root.optJSONObject("channelDaily")?.let { obj ->
                obj.keys().forEach { date ->
                    val dObj = obj.optJSONObject(date) ?: return@forEach
                    val dayMap = LinkedHashMap<String, ChannelByteTotal>()
                    dObj.keys().forEach { key ->
                        val v = dObj.optJSONObject(key) ?: return@forEach
                        dayMap[key] = ChannelByteTotal(
                            v.optLong("rx", 0L).coerceAtLeast(0L),
                            v.optLong("tx", 0L).coerceAtLeast(0L)
                        )
                    }
                    state.channelDaily[date] = dayMap
                }
            }
            root.optJSONObject("channelHourly")?.let { obj ->
                obj.keys().forEach { hour ->
                    val hObj = obj.optJSONObject(hour) ?: return@forEach
                    val hourMap = LinkedHashMap<String, ChannelByteTotal>()
                    hObj.keys().forEach { key ->
                        val v = hObj.optJSONObject(key) ?: return@forEach
                        hourMap[key] = ChannelByteTotal(
                            v.optLong("rx", 0L).coerceAtLeast(0L),
                            v.optLong("tx", 0L).coerceAtLeast(0L)
                        )
                    }
                    state.channelHourly[hour] = hourMap
                }
            }
            root.optJSONObject("lastAppCounters")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optJSONObject(key) ?: return@forEach
                    state.lastAppCounters[key] = decodeAppByteTotal(v)
                }
            }
            root.optJSONObject("appMeta")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optJSONObject(key) ?: return@forEach
                    state.appMeta[key] = AppTrafficMeta(
                        key = key,
                        uid = v.optInt("uid", -1),
                        label = v.optString("label", key)
                    )
                }
            }
            root.optJSONObject("appDaily")?.let { obj ->
                obj.keys().forEach { date ->
                    val dObj = obj.optJSONObject(date) ?: return@forEach
                    val appsMap = LinkedHashMap<String, LinkedHashMap<String, AppByteTotal>>()
                    dObj.keys().forEach { appKey ->
                        val aObj = dObj.optJSONObject(appKey) ?: return@forEach
                        val ifacesMap = LinkedHashMap<String, AppByteTotal>()
                        aObj.keys().forEach { iface ->
                            val v = aObj.optJSONObject(iface) ?: return@forEach
                            ifacesMap[iface] = decodeAppByteTotal(v)
                        }
                        appsMap[appKey] = ifacesMap
                    }
                    state.appDaily[date] = appsMap
                }
            }
            state
        } catch (error: Exception) {
            if (strict) throw error
            TrafficHistoryState()
        }
    }

    private fun decodeAppByteTotal(v: JSONObject): AppByteTotal {
        val bytes = v.optLong("b", 0L).coerceAtLeast(0L)
        val pkts = v.optLong("p", 0L).coerceAtLeast(0L)
        val rb = if (v.has("rb")) v.optLong("rb", 0L).coerceAtLeast(0L) else 0L
        val tb = if (v.has("tb")) v.optLong("tb", 0L).coerceAtLeast(0L) else bytes
        val rp = if (v.has("rp")) v.optLong("rp", 0L).coerceAtLeast(0L) else 0L
        val tp = if (v.has("tp")) v.optLong("tp", 0L).coerceAtLeast(0L) else pkts
        return AppByteTotal(
            bytes = bytes,
            packets = pkts,
            rxBytes = rb,
            txBytes = tb,
            rxPackets = rp,
            txPackets = tp
        )
    }
}
