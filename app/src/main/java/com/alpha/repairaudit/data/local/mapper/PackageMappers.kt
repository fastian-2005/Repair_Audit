package com.alpha.repairaudit.data.local.mapper

import com.alpha.repairaudit.core.model.*
import org.json.JSONArray
import org.json.JSONObject

object PackageMappers {
    private fun JSONObject.nullable(k: String) = opt(k).takeUnless { it == JSONObject.NULL }
    fun app(p: InstalledPackage): JSONObject = JSONObject().apply {
        put("packageName", p.packageName)
        put("appLabel", p.appLabel ?: JSONObject.NULL)
        put("versionName", p.versionName ?: JSONObject.NULL)
        put("versionCode", p.versionCode ?: JSONObject.NULL)
        put("firstInstall", p.firstInstallAtEpochMillis ?: JSONObject.NULL)
        put("lastUpdate", p.lastUpdateAtEpochMillis ?: JSONObject.NULL)
        put("enabled", p.enabledState ?: JSONObject.NULL)
        put("components", p.componentStates?.let { JSONObject(it) } ?: JSONObject.NULL)
        put("status", p.metadataStatus.name)
    }
    fun app(o: JSONObject) = InstalledPackage(o.getString("packageName"), o.nullable("appLabel") as? String,
        o.nullable("versionName") as? String, (o.nullable("versionCode") as? Number)?.toLong(),
        (o.nullable("firstInstall") as? Number)?.toLong(), (o.nullable("lastUpdate") as? Number)?.toLong(),
        (o.nullable("enabled") as? Number)?.toInt(), (o.nullable("components") as? JSONObject)?.let { c ->
            c.keys().asSequence().associateWith { c.getInt(it) }
        }, PackageMetadataStatus.valueOf(o.getString("status")))
    fun encode(e: PackageChangeEvent): String = JSONObject().apply {
        put("id", e.id); put("sessionId", e.sessionId); put("type", e.type.name)
        put("before", e.before?.let(::app) ?: JSONObject.NULL); put("after", e.after?.let(::app) ?: JSONObject.NULL)
        put("eventAt", e.eventAtEpochMillis ?: JSONObject.NULL); put("collectedAt", e.collectedAtEpochMillis)
        put("classification", e.classification.name)
    }.toString()
    fun event(s: String): PackageChangeEvent = JSONObject(s).let {
        PackageChangeEvent(it.getString("id"), it.getString("sessionId"), PackageChangeType.valueOf(it.getString("type")),
            (it.nullable("before") as? JSONObject)?.let(::app), (it.nullable("after") as? JSONObject)?.let(::app),
            (it.nullable("eventAt") as? Number)?.toLong(), it.getLong("collectedAt"),
            EvidenceClassification.valueOf(it.getString("classification")))
    }
    fun encode(s: PackageInventorySnapshot): String = JSONObject().apply {
        put("visibility", s.inventory.visibility.name)
        put("packages", JSONArray().apply { s.inventory.packages.sortedBy { it.packageName }.forEach { put(app(it)) } })
    }.toString()
    fun inventory(s: String): PackageInventory = JSONObject(s).let { o ->
        val a = o.getJSONArray("packages")
        PackageInventory(PackageVisibility.valueOf(o.getString("visibility")), (0 until a.length()).map { app(a.getJSONObject(it)) })
    }
}
