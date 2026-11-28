package com.alpha.repairaudit.data.local.converter

import androidx.room.TypeConverter
import org.json.JSONArray

/** Compact, reversible converters for the small primitive collections used in Room metadata. */
class Converters {
    @TypeConverter fun stringsToJson(value: List<String>?): String = JSONArray(value ?: emptyList<String>()).toString()
    @TypeConverter fun jsonToStrings(value: String?): List<String> = if (value.isNullOrBlank()) emptyList() else {
        val array = JSONArray(value); (0 until array.length()).map { array.getString(it) }
    }
    @TypeConverter fun stringMapToJson(value: Map<String, String>?): String =
        org.json.JSONObject(value ?: emptyMap<String, String>()).toString()
    @TypeConverter fun jsonToStringMap(value: String?): Map<String, String> = if (value.isNullOrBlank()) emptyMap() else {
        val json = org.json.JSONObject(value); json.keys().asSequence().associateWith { json.getString(it) }
    }
}
