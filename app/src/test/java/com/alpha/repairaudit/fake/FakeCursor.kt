package com.alpha.repairaudit.fake

import android.content.ContentResolver
import android.database.CharArrayBuffer
import android.database.ContentObserver
import android.database.Cursor
import android.database.DataSetObserver
import android.net.Uri
import android.os.Bundle

/**
 * Pure JVM test implementation of [Cursor] that does not invoke Android runtime stubs.
 */
class FakeCursor(
    private val columns: Array<String>,
    private val rows: List<Array<Any?>>
) : Cursor {
    private var position = -1
    private var closed = false

    override fun getCount(): Int = rows.size
    override fun getPosition(): Int = position

    override fun move(offset: Int): Boolean = moveToPosition(position + offset)

    override fun moveToPosition(position: Int): Boolean {
        if (position < -1) {
            this.position = -1
            return false
        }
        if (position >= rows.size) {
            this.position = rows.size
            return false
        }
        this.position = position
        return position in rows.indices
    }

    override fun moveToFirst(): Boolean = moveToPosition(0)
    override fun moveToLast(): Boolean = moveToPosition(rows.size - 1)
    override fun moveToNext(): Boolean = moveToPosition(position + 1)
    override fun moveToPrevious(): Boolean = moveToPosition(position - 1)

    override fun isFirst(): Boolean = rows.isNotEmpty() && position == 0
    override fun isLast(): Boolean = rows.isNotEmpty() && position == rows.size - 1
    override fun isBeforeFirst(): Boolean = position < 0
    override fun isAfterLast(): Boolean = position >= rows.size

    override fun getColumnIndex(columnName: String): Int = columns.indexOf(columnName)

    override fun getColumnIndexOrThrow(columnName: String): Int {
        val idx = getColumnIndex(columnName)
        if (idx < 0) throw IllegalArgumentException("Column '$columnName' does not exist")
        return idx
    }

    override fun getColumnName(columnIndex: Int): String = columns[columnIndex]
    override fun getColumnNames(): Array<String> = columns
    override fun getColumnCount(): Int = columns.size

    private fun currentValue(columnIndex: Int): Any? = rows[position][columnIndex]

    override fun getBlob(columnIndex: Int): ByteArray = currentValue(columnIndex) as? ByteArray ?: ByteArray(0)
    override fun getString(columnIndex: Int): String? = currentValue(columnIndex)?.toString()
    override fun copyStringToBuffer(columnIndex: Int, buffer: CharArrayBuffer) {}
    override fun getShort(columnIndex: Int): Short = (currentValue(columnIndex) as? Number)?.toShort() ?: 0
    override fun getInt(columnIndex: Int): Int = (currentValue(columnIndex) as? Number)?.toInt() ?: 0
    override fun getLong(columnIndex: Int): Long = (currentValue(columnIndex) as? Number)?.toLong() ?: 0L
    override fun getFloat(columnIndex: Int): Float = (currentValue(columnIndex) as? Number)?.toFloat() ?: 0f
    override fun getDouble(columnIndex: Int): Double = (currentValue(columnIndex) as? Number)?.toDouble() ?: 0.0

    override fun getType(columnIndex: Int): Int = when (currentValue(columnIndex)) {
        null -> Cursor.FIELD_TYPE_NULL
        is Int, is Long, is Short, is Byte -> Cursor.FIELD_TYPE_INTEGER
        is Float, is Double -> Cursor.FIELD_TYPE_FLOAT
        is ByteArray -> Cursor.FIELD_TYPE_BLOB
        else -> Cursor.FIELD_TYPE_STRING
    }

    override fun isNull(columnIndex: Int): Boolean = currentValue(columnIndex) == null

    @Deprecated("Deprecated in Java")
    override fun deactivate() {}

    @Deprecated("Deprecated in Java")
    override fun requery(): Boolean = true

    override fun close() {
        closed = true
    }

    override fun isClosed(): Boolean = closed
    override fun registerContentObserver(observer: ContentObserver) {}
    override fun unregisterContentObserver(observer: ContentObserver) {}
    override fun registerDataSetObserver(observer: DataSetObserver) {}
    override fun unregisterDataSetObserver(observer: DataSetObserver) {}
    override fun setNotificationUri(cr: ContentResolver, uri: Uri) {}
    override fun getNotificationUri(): Uri? = null
    override fun getWantsAllOnMoveCalls(): Boolean = false
    override fun setExtras(extras: Bundle) {}
    override fun getExtras(): Bundle = throw UnsupportedOperationException("Bundle extras unavailable in JVM test")
    override fun respond(extras: Bundle): Bundle = throw UnsupportedOperationException("Bundle respond unavailable in JVM test")
}
